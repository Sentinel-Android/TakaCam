package com.adityavarma.phonecam_link

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/** Owns either a phone-created Wi-Fi Direct group or a local-only PC group join. */
class WifiDirectController(context: Context) {
    private val appContext = context.applicationContext
    private val manager =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val handler = Handler(Looper.getMainLooper())
    private val channel = manager?.initialize(appContext, Looper.getMainLooper()) {
        if (snapshot().role != "pcHost") {
            updateState(active = false, status = "Wi-Fi Direct channel lost; tap Refresh")
        }
    }

    fun ensureGroup(recreate: Boolean = false) {
        val operation = nextGroupOperation()
        releasePcGroupConnection(updateStatus = false)
        if (manager == null || channel == null ||
            !appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
        ) {
            updateState(active = false, status = "Wi-Fi Direct is not supported on this phone")
            return
        }
        if (!hasPermission()) {
            updateState(active = false, status = "Nearby Wi-Fi devices permission is required")
            return
        }
        handler.post {
            if (!isCurrentOperation(operation)) return@post
            if (recreate) removeThenCreate(operation) else inspectOrCreate(operation)
        }
    }

    fun refresh() = ensureGroup(recreate = false)

    fun joinPcGroup(
        ssid: String,
        passphrase: String,
        completed: (Boolean, String) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            completed(false, "Scanning PC Wi-Fi Direct QR codes requires Android 10 or newer")
            return
        }
        if (!hasPermission()) {
            completed(false, "Nearby Wi-Fi devices permission is required")
            return
        }
        if (ssid.isBlank() || passphrase.length !in 8..63) {
            completed(false, "The QR code does not contain valid Wi-Fi Direct credentials")
            return
        }

        nextGroupOperation()
        releasePcGroupConnection(updateStatus = false)
        updateState(
            active = false,
            ssid = ssid,
            passphrase = "",
            interfaceName = "",
            role = "pcHost",
            status = "Waiting for Android to approve the PC Wi-Fi Direct group…",
        )
        leaveOwnedGroupThen {
            requestPcGroup(ssid, passphrase, completed)
        }
    }

    private fun requestPcGroup(
        ssid: String,
        passphrase: String,
        completed: (Boolean, String) -> Unit,
    ) {
        val delivered = AtomicBoolean(false)
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(passphrase)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (pcGroupCallback !== this) return
                val changed = pcGroupNetwork != network
                pcGroupNetwork = network
                val bound = connectivityManager.bindProcessToNetwork(network)
                val linkProperties = connectivityManager.getLinkProperties(network)
                val interfaceName = linkProperties?.interfaceName.orEmpty()
                val groupOwnerAddress = linkProperties?.routes
                    ?.firstOrNull { it.isDefaultRoute && it.gateway != null }
                    ?.gateway
                    ?.hostAddress
                    ?: linkProperties?.routes
                    ?.firstOrNull { it.gateway != null }
                    ?.gateway
                    ?.hostAddress
                    .orEmpty()
                val message = if (bound) {
                    "Connected to the PC-hosted Wi-Fi Direct group"
                } else {
                    "Android joined the PC group but could not bind PhoneCam to it"
                }
                updateState(
                    active = bound,
                    ssid = ssid,
                    passphrase = "",
                    interfaceName = interfaceName,
                    peerAddress = groupOwnerAddress,
                    role = "pcHost",
                    status = message,
                )
                if (bound && changed) CameraStreamingService.onPcGroupAvailable()
                if (delivered.compareAndSet(false, true)) {
                    handler.post { completed(bound, message) }
                }
            }

            override fun onLost(network: Network) {
                if (pcGroupCallback !== this || pcGroupNetwork != network) return
                pcGroupNetwork = null
                connectivityManager.bindProcessToNetwork(null)
                updateState(
                    active = false,
                    interfaceName = "",
                    peerAddress = "",
                    status = "PC-hosted Wi-Fi Direct group disconnected",
                )
            }

            override fun onUnavailable() {
                if (pcGroupCallback !== this) return
                val message = "Android could not join the PC-hosted Wi-Fi Direct group"
                updateState(
                    active = false,
                    interfaceName = "",
                    peerAddress = "",
                    status = message,
                )
                if (delivered.compareAndSet(false, true)) {
                    handler.post { completed(false, message) }
                }
            }
        }
        pcGroupCallback = callback
        runCatching { connectivityManager.requestNetwork(request, callback, 30_000) }
            .onFailure {
                pcGroupCallback = null
                val message = "Could not request the PC Wi-Fi Direct network: ${it.message}"
                updateState(active = false, status = message)
                if (delivered.compareAndSet(false, true)) completed(false, message)
            }
    }

    fun releasePcGroupConnection(updateStatus: Boolean = true) {
        val previous = pcGroupCallback
        pcGroupCallback = null
        pcGroupNetwork = null
        previous?.let { callback ->
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
        }
        connectivityManager.bindProcessToNetwork(null)
        if (updateStatus && snapshot().role == "pcHost") {
            updateState(
                active = false,
                ssid = "",
                passphrase = "",
                interfaceName = "",
                peerAddress = "",
                status = "PC-hosted Wi-Fi Direct group disconnected",
            )
        }
    }

    fun leaveOrClose(completed: (Boolean, String) -> Unit) {
        if (snapshot().role == "pcHost") {
            nextGroupOperation()
            releasePcGroupConnection(updateStatus = true)
            completed(true, "Left the PC-hosted Wi-Fi Direct group")
        } else {
            removeGroup(completed)
        }
    }

    fun removeGroup(completed: ((Boolean, String) -> Unit)? = null) {
        // A phone that joined a PC-hosted group does not own a WifiP2pManager
        // group. Calling removeGroup in that role returns BUSY on some devices
        // and can overwrite a successful NetworkSpecifier connection state.
        if (snapshot().role != "androidHost") {
            completed?.invoke(true, "Wi-Fi Direct group is already closed")
            return
        }
        val operation = nextGroupOperation()
        val localManager = manager
        val localChannel = channel
        if (localManager == null || localChannel == null || !hasPermission()) {
            completed?.invoke(false, "Wi-Fi Direct unavailable or Nearby Wi-Fi devices permission is missing")
            return
        }
        fun closed() {
            updateState(
                active = false,
                ssid = "",
                passphrase = "",
                interfaceName = "",
                peerAddress = "",
                status = "Wi-Fi Direct group closed",
            )
            completed?.invoke(true, "Wi-Fi Direct group closed")
        }
        fun failed(message: String) {
            updateState(status = message)
            completed?.invoke(false, message)
        }
        handler.post {
            if (!isCurrentOperation(operation)) return@post
            runCatching {
                localManager.requestGroupInfo(localChannel) { group ->
                    if (!isCurrentOperation(operation)) return@requestGroupInfo
                    if (group?.isGroupOwner != true) {
                        closed()
                        return@requestGroupInfo
                    }
                    runCatching {
                        localManager.removeGroup(localChannel, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                if (isCurrentOperation(operation)) closed()
                            }

                            override fun onFailure(reason: Int) {
                                if (isCurrentOperation(operation)) {
                                    failed("Could not close Wi-Fi Direct group (code $reason)")
                                }
                            }
                        })
                    }.onFailure {
                        if (isCurrentOperation(operation)) failed("Wi-Fi Direct unavailable: ${it.message}")
                    }
                }
            }.onFailure {
                if (isCurrentOperation(operation)) failed("Wi-Fi Direct unavailable: ${it.message}")
            }
        }
    }

    /** Leaves only a group actually owned by this phone before joining the PC. */
    private fun leaveOwnedGroupThen(completed: () -> Unit) {
        val localManager = manager
        val localChannel = channel
        if (localManager == null || localChannel == null || !hasPermission()) {
            completed()
            return
        }
        handler.post {
            runCatching {
                localManager.requestGroupInfo(localChannel) { group ->
                    if (group?.isGroupOwner != true) {
                        completed()
                        return@requestGroupInfo
                    }
                    runCatching {
                        localManager.removeGroup(
                            localChannel,
                            object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    handler.postDelayed({ completed() }, 350)
                                }

                                override fun onFailure(reason: Int) {
                                    // A stale/busy group should not prevent the explicit
                                    // NetworkSpecifier request from being attempted.
                                    handler.postDelayed({ completed() }, 350)
                                }
                            },
                        )
                    }.onFailure { completed() }
                }
            }.onFailure { completed() }
        }
    }

    private fun inspectOrCreate(operation: Long) {
        if (!isCurrentOperation(operation)) return
        val localManager = manager ?: return
        val localChannel = channel ?: return
        updateState(status = "Checking Wi-Fi Direct group…", role = "androidHost")
        runCatching {
            localManager.requestGroupInfo(localChannel) { group ->
                if (!isCurrentOperation(operation)) return@requestGroupInfo
                if (group != null && group.isGroupOwner) publish(group, operation) else createGroup(true, operation)
            }
        }.onFailure {
            updateState(status = "Wi-Fi Direct unavailable: ${it.message}")
        }
    }

    private fun removeThenCreate(operation: Long) {
        if (!isCurrentOperation(operation)) return
        val localManager = manager ?: return
        val localChannel = channel ?: return
        updateState(active = false, status = "Recreating Wi-Fi Direct group…", role = "androidHost")
        runCatching {
            localManager.removeGroup(localChannel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    handler.postDelayed({ createGroup(false, operation) }, 350)
                }

                override fun onFailure(reason: Int) {
                    handler.postDelayed({ createGroup(false, operation) }, 350)
                }
            })
        }.onFailure { createGroup(false, operation) }
    }

    private fun createGroup(recoverBusy: Boolean, operation: Long) {
        if (!isCurrentOperation(operation)) return
        val localManager = manager ?: return
        val localChannel = channel ?: return
        updateState(active = false, status = "Creating Wi-Fi Direct group…", role = "androidHost")
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() = pollGroupInfo(0, operation = operation)

            override fun onFailure(reason: Int) {
                if (!isCurrentOperation(operation)) return
                if (reason == WifiP2pManager.BUSY && recoverBusy) {
                    removeThenCreate(operation)
                } else {
                    pollGroupInfo(reason, operation = operation)
                }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                localManager.createGroup(localChannel, configuredGroup(), listener)
            } else {
                @Suppress("DEPRECATION")
                localManager.createGroup(localChannel, listener)
            }
        }.onFailure {
            updateState(active = false, status = "Wi-Fi Direct group failed: ${it.message}")
        }
    }

    private fun pollGroupInfo(lastReason: Int, attempt: Int = 0, operation: Long) {
        if (!isCurrentOperation(operation)) return
        val localManager = manager ?: return
        val localChannel = channel ?: return
        handler.postDelayed({
            if (!hasPermission() || !isCurrentOperation(operation)) return@postDelayed
            runCatching {
                localManager.requestGroupInfo(localChannel) { group ->
                    if (!isCurrentOperation(operation)) return@requestGroupInfo
                    if (group != null && group.isGroupOwner) {
                        publish(group, operation)
                    } else if (attempt < 20) {
                        pollGroupInfo(lastReason, attempt + 1, operation)
                    } else {
                        updateState(
                            active = false,
                            status = "Wi-Fi Direct group did not become ready (code $lastReason)",
                        )
                    }
                }
            }.onFailure {
                updateState(active = false, status = "Wi-Fi Direct unavailable: ${it.message}")
            }
        }, if (attempt == 0) 250L else 500L)
    }

    private fun publish(group: WifiP2pGroup, operation: Long) {
        if (!isCurrentOperation(operation)) return
        val ssid = group.networkName.orEmpty()
        val passphrase = group.passphrase.orEmpty()
        if (ssid.isBlank() || passphrase.isBlank()) {
            updateState(
                active = false,
                status = "Group exists but credentials are not ready; tap Refresh",
            )
            pollGroupInfo(0, 1, operation)
            return
        }
        updateState(
            active = true,
            ssid = ssid,
            passphrase = passphrase,
            interfaceName = group.`interface`.orEmpty(),
            peerAddress = "",
            role = "androidHost",
            status = "Wi-Fi Direct ready",
        )
    }

    private fun configuredGroup(): WifiP2pConfig {
        val preferences = appContext.getSharedPreferences("phonecam_wifi_direct", Context.MODE_PRIVATE)
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        fun randomText(length: Int): String = buildString(length) {
            repeat(length) { append(alphabet[SecureRandom().nextInt(alphabet.length)]) }
        }
        val ssid = preferences.getString("ssid", null) ?: "DIRECT-${randomText(2)}-PhoneCam"
        val passphrase = preferences.getString("passphrase", null) ?: randomText(12)
        preferences.edit().putString("ssid", ssid).putString("passphrase", passphrase).apply()
        return WifiP2pConfig.Builder()
            .setNetworkName(ssid)
            .setPassphrase(passphrase)
            .enablePersistentMode(false)
            .build()
    }

    private fun hasPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        // Keep the app-owned network request across activity recreation.
        @Volatile private var pcGroupNetwork: Network? = null
        @Volatile private var pcGroupCallback: ConnectivityManager.NetworkCallback? = null
        private val lock = Any()
        private var groupOperation = 0L
        private var state = WifiDirectState()

        private fun nextGroupOperation(): Long = synchronized(lock) { ++groupOperation }
        private fun isCurrentOperation(operation: Long): Boolean = synchronized(lock) { operation == groupOperation }

        fun snapshot(): WifiDirectState = synchronized(lock) { state.copy() }

        private fun updateState(
            active: Boolean? = null,
            ssid: String? = null,
            passphrase: String? = null,
            interfaceName: String? = null,
            peerAddress: String? = null,
            role: String? = null,
            status: String? = null,
        ) {
            synchronized(lock) {
                state = state.copy(
                    active = active ?: state.active,
                    ssid = ssid ?: state.ssid,
                    passphrase = passphrase ?: state.passphrase,
                    interfaceName = interfaceName ?: state.interfaceName,
                    peerAddress = peerAddress ?: state.peerAddress,
                    role = role ?: state.role,
                    status = status ?: state.status,
                )
            }
        }
    }
}

data class WifiDirectState(
    val active: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val interfaceName: String = "",
    val peerAddress: String = "",
    val role: String = "",
    val status: String = "Wi-Fi Direct inactive",
)
