package com.adityavarma.phonecam_link.experimental

import com.adityavarma.phonecam_link.CameraCatalog
import com.adityavarma.phonecam_link.LensChoice
import com.adityavarma.phonecam_link.NetworkAddresses

import android.content.Context
import android.os.Build
import android.os.SystemClock
import org.json.JSONObject
import org.json.JSONArray
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Compatible applications on the selected Direct group or attached LAN. */
class GroupRosterManager(context: Context) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private val peers = ConcurrentHashMap<String, Peer>()
    private val requestedReceivers = ConcurrentHashMap.newKeySet<String>()
    private val deviceId = appContext
        .getSharedPreferences("phonecam_group_roster", Context.MODE_PRIVATE)
        .let { preferences ->
            preferences.getString("device_id", null) ?: UUID.randomUUID().toString().also {
                preferences.edit().putString("device_id", it).apply()
            }
        }
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var listenerThread: Thread? = null
    @Volatile private var groupId = ""
    @Volatile private var groupOwner = false

    private data class Peer(
        val deviceId: String,
        val name: String,
        val address: String,
        val deviceType: String,
        val groupOwner: Boolean,
        val canSendCamera: Boolean,
        val canReceiveCamera: Boolean,
        val cameraReady: Boolean,
        val streamingPeers: Set<String>,
        val lastSeenMs: Long,
    )

    fun start() {
        if (disposed.get() || !running.compareAndSet(false, true)) return
        listenerThread = thread(name = "PhoneCam-GroupRoster", isDaemon = true) {
            listen()
        }
    }

    fun dispose() {
        disposed.set(true)
        stop()
    }

    fun stop() {
        running.set(false)
        runCatching { socket?.close() }
        socket = null
        val listener = listenerThread
        listener?.interrupt()
        if (listener != null && listener !== Thread.currentThread()) {
            runCatching { listener.join(1_000) }
        }
        listenerThread = null
        peers.clear()
        requestedReceivers.clear()
    }

    @Synchronized fun updateContext(groupId: String, groupOwner: Boolean) {
        val networkChanged = this.groupId != groupId
        if (networkChanged) stop()
        this.groupId = groupId
        this.groupOwner = groupOwner
        if (networkChanged && groupId.isNotBlank()) start()
    }

    fun discover(groupId: String, groupOwner: Boolean): List<Map<String, Any>> {
        updateContext(groupId, groupOwner)
        if (groupId.isBlank()) return emptyList()
        start()
        repeat(2) {
            send(probe())
            if (it == 0) Thread.sleep(180)
        }
        Thread.sleep(420)
        val cutoff = SystemClock.elapsedRealtime() - PEER_TTL_MS
        peers.entries.removeIf { it.value.lastSeenMs < cutoff || (groupId == NetworkScope.LAN_CONTEXT && !isLanAddress(InetAddress.getByName(it.value.address))) }
        val result = peers.values
            .filter { it.deviceId != deviceId && it.lastSeenMs >= cutoff }
            .sortedWith(compareBy<Peer>({ it.deviceType != "phone" }, { it.name.lowercase() }))
            .map(::asMap)
            .toMutableList()
        result.add(0, selfMap())
        return result
    }

    fun requestStream(address: String, targetDeviceId: String, start: Boolean): Boolean {
        if (address.isBlank() || targetDeviceId.isBlank() || groupId.isBlank()) return false
        val peer = peers[targetDeviceId] ?: return false
        if (peer.address != address || SystemClock.elapsedRealtime() - peer.lastSeenMs > PEER_TTL_MS) return false
        if (groupId == NetworkScope.LAN_CONTEXT && !isLanAddress(InetAddress.getByName(address))) return false
        if (start) requestedReceivers.add(targetDeviceId) else requestedReceivers.remove(targetDeviceId)
        val payload = JSONObject()
            .put("protocol", PROTOCOL)
            .put("type", "stream")
            .put("groupId", groupId)
            .put("deviceId", deviceId)
            .put("targetDeviceId", targetDeviceId)
            .put("start", start)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val target = runCatching { InetAddress.getByName(address) }.getOrNull() ?: return false
        repeat(2) {
            runCatching {
                DatagramSocket().use { sender ->
                    sender.send(DatagramPacket(payload, payload.size, target, PORT))
                }
            }
        }
        return true
    }

    private fun lanInterfaces(): List<NetworkInterface> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter {
            val name = it.name.lowercase()
            it.isUp && !it.isLoopback && !name.contains("p2p") && !name.contains("direct") &&
                (name.contains("wlan") || name.contains("wifi") || name.startsWith("wl"))
        }
    }.getOrDefault(emptyList())

    private fun isLanAddress(address: InetAddress): Boolean = address is Inet4Address &&
        lanInterfaces().any { network -> network.interfaceAddresses.any {
            NetworkScope.matchesIpv4Prefix(it.address.address, address.address, it.networkPrefixLength.toInt())
        } }

    private fun contextActive(): Boolean = groupId == NetworkScope.LAN_CONTEXT || WifiDirectController.snapshot().active

    private fun listen() {
        try {
            val localSocket = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 900
                bind(InetSocketAddress(PORT))
            }
            socket = localSocket
            val buffer = ByteArray(8192)
            var nextPresence = 0L
            while (running.get()) {
                if (SystemClock.elapsedRealtime() >= nextPresence && groupId.isNotBlank() && contextActive()) {
                    send(probe())
                    send(presence())
                    nextPresence = SystemClock.elapsedRealtime() + 2_000
                }
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    localSocket.receive(packet)
                    handle(packet)
                } catch (_: SocketTimeoutException) {
                    // Periodically wake so stop() is prompt.
                }
            }
        } catch (_: SocketException) {
            // Socket closure is the normal shutdown path.
        } finally {
            socket = null
        }
    }

    private fun handle(packet: DatagramPacket) {
        val json = runCatching {
            JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
        }.getOrNull() ?: return
        if (!contextActive()) return
        if (groupId == NetworkScope.LAN_CONTEXT && !isLanAddress(packet.address)) return
        if (json.optString("protocol") != PROTOCOL) return
        if (json.optString("groupId") != groupId || groupId.isBlank()) return
        when (json.optString("type")) {
            "probe" -> send(presence(), packet.address, packet.port)
            "presence" -> {
                val remoteId = json.optString("deviceId")
                if (remoteId.isBlank() || remoteId == deviceId) return
                val source = packet.address.hostAddress.orEmpty()
                // The packet source is the address that actually reached this
                // Wi-Fi Direct interface. An advertised address can belong to
                // the phone's normal Wi-Fi connection and is not necessarily
                // reachable by other members of the Direct group.
                val address = source
                val streaming = json.optJSONArray("streamingPeers")
                val streamingPeers = buildSet {
                    if (streaming != null) {
                        repeat(streaming.length()) { index ->
                            streaming.optString(index).takeIf(String::isNotBlank)?.let(::add)
                        }
                    }
                }
                peers[remoteId] = Peer(
                    deviceId = remoteId,
                    name = json.optString("name", "PhoneCam device").take(80),
                    address = address,
                    deviceType = json.optString("deviceType", "pc"),
                    groupOwner = json.optBoolean("groupOwner"),
                    canSendCamera = json.optBoolean("canSendCamera"),
                    canReceiveCamera = json.optBoolean("canReceiveCamera"),
                    cameraReady = json.optBoolean("cameraReady"),
                    streamingPeers = streamingPeers,
                    lastSeenMs = SystemClock.elapsedRealtime(),
                )
            }
            "stream" -> {
                if (json.optString("targetDeviceId") != deviceId) return
                val source = packet.address.hostAddress.orEmpty()
                val peer = peers[json.optString("deviceId")] ?: return
                if (peer.address != source) return
                if (!json.optBoolean("start", true)) {
                    CameraStreamingService.disconnectPeer(source)
                }
            }
        }
    }

    private fun probe(): ByteArray = JSONObject()
        .put("protocol", PROTOCOL)
        .put("type", "probe")
        .put("groupId", groupId)
        .put("deviceId", deviceId)
        .toString()
        .toByteArray(Charsets.UTF_8)

    private fun presence(): ByteArray {
        val direct = WifiDirectController.snapshot()
        val address = if (groupId == NetworkScope.LAN_CONTEXT) selfAddress() else NetworkAddresses.forInterface(direct.interfaceName)
            ?: NetworkAddresses.all()["wifiDirect"]
            ?: NetworkAddresses.all()["wifi"]
            ?: ""
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("type", "presence")
            .put("groupId", groupId)
            .put("deviceId", deviceId)
            .put("name", deviceName())
            .put("address", address)
            .put("deviceType", "phone")
            .put("groupOwner", groupOwner)
            .put("canSendCamera", true)
            .put("canReceiveCamera", false)
            .put("cameraReady", CameraStreamingService.isRunning())
            .put("streamingPeers", JSONArray(CameraStreamingService.streamingPeerAddresses().toList()))
            .put("requestedReceivers", JSONArray(requestedReceivers.toList()))
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    private fun send(payload: ByteArray, directTarget: InetAddress? = null, directPort: Int = PORT) {
        val targets = linkedSetOf<InetAddress>()
        directTarget?.let(targets::add)
        if (directTarget == null) {
            if (groupId == NetworkScope.LAN_CONTEXT) {
                lanInterfaces().flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }
                    .filterIsInstance<Inet4Address>().forEach(targets::add)
            } else {
            runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let(targets::add)
            runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
                    .flatMap { it.interfaceAddresses }
                    .mapNotNull { it.broadcast }
                    .filterIsInstance<Inet4Address>()
                    .forEach(targets::add)
            }
            WifiDirectController.snapshot().peerAddress
                .takeIf(String::isNotBlank)
                ?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }
                ?.let(targets::add)
            }
        }
        if (directTarget == null) {
            peers.values.filter { groupId != NetworkScope.LAN_CONTEXT || isLanAddress(InetAddress.getByName(it.address)) }.forEach { peer ->
                runCatching { InetAddress.getByName(peer.address) }.getOrNull()?.let(targets::add)
            }
        }
        targets.forEach { target ->
            runCatching {
                (socket ?: DatagramSocket()).let { sender ->
                    sender.broadcast = true
                    sender.send(DatagramPacket(payload, payload.size, target, directPort))
                    if (sender !== socket) sender.close()
                }
            }
        }
    }

    private fun selfMap(): Map<String, Any> = mapOf(
        "deviceId" to deviceId,
        "name" to deviceName(),
        "address" to selfAddress(),
        "deviceType" to "phone",
        "groupOwner" to groupOwner,
        "canSendCamera" to true,
        "canReceiveCamera" to false,
        "cameraReady" to CameraStreamingService.isRunning(),
        "streaming" to CameraStreamingService.streamingPeerAddresses().isNotEmpty(),
        "streamingAnywhere" to CameraStreamingService.streamingPeerAddresses().isNotEmpty(),
        "streamingPeerCount" to CameraStreamingService.streamingPeerAddresses().size,
        "self" to true,
        "compatible" to true,
    )

    private fun asMap(peer: Peer): Map<String, Any> = mapOf(
        "deviceId" to peer.deviceId,
        "name" to peer.name,
        "address" to peer.address,
        "deviceType" to peer.deviceType,
        "groupOwner" to peer.groupOwner,
        "canSendCamera" to peer.canSendCamera,
        "canReceiveCamera" to peer.canReceiveCamera,
        "cameraReady" to peer.cameraReady,
        "streaming" to peer.streamingPeers.any { it == selfAddress() },
        "streamingAnywhere" to peer.streamingPeers.isNotEmpty(),
        "streamingPeerCount" to peer.streamingPeers.size,
        "self" to false,
        "compatible" to true,
    )

    private fun selfAddress(): String = if (groupId == NetworkScope.LAN_CONTEXT) {
        lanInterfaces().flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }?.hostAddress.orEmpty()
    } else NetworkAddresses.forInterface(WifiDirectController.snapshot().interfaceName).orEmpty()

    private fun deviceName(): String = listOf(Build.MANUFACTURER, Build.MODEL)
        .filter(String::isNotBlank)
        .joinToString(" ")
        .ifBlank { "Android phone" }

    companion object {
        private var sharedInstance: GroupRosterManager? = null

        @Synchronized fun shared(context: Context): GroupRosterManager =
            sharedInstance ?: GroupRosterManager(context.applicationContext).also { sharedInstance = it }

        @Synchronized fun onPcGroupAvailable() {
            sharedInstance?.let { roster ->
                synchronized(roster) {
                    if (roster.groupId.isNotBlank() && roster.groupId != NetworkScope.LAN_CONTEXT) {
                        roster.stop()
                        roster.start()
                    }
                }
            }
        }

        @Synchronized fun closeShared() {
            sharedInstance?.dispose()
            sharedInstance = null
        }

        const val PORT = 27185
        private const val PROTOCOL = "PCL_GROUP_1"
        // Keep a verified member through several missed UDP probes. Broadcast
        // delivery on Windows/Android is best effort and one missed response
        // must not make a row disappear and reappear in the UI.
        private const val PEER_TTL_MS = 30_000L
    }
}
