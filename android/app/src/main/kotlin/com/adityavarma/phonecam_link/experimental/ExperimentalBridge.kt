package com.adityavarma.phonecam_link.experimental

import android.app.Activity
import android.content.ContextWrapper
import io.flutter.plugin.common.BinaryMessenger
import com.adityavarma.phonecam_link.CameraCatalog
import com.adityavarma.phonecam_link.LensChoice
import com.adityavarma.phonecam_link.NetworkAddresses

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import kotlin.concurrent.thread

class ExperimentalBridge(private val activity: Activity, messenger: BinaryMessenger, private var transport: String = "wifiDirect") : ContextWrapper(activity) {
    private lateinit var channel: MethodChannel
    private var pendingStart: Pair<Map<String, Any?>, MethodChannel.Result>? = null
    private var pendingWifiDirectResult: MethodChannel.Result? = null
    private var pendingWifiDirectScan = false
    private lateinit var cameraCatalog: CameraCatalog
    private lateinit var wifiDirectController: WifiDirectController
    private lateinit var groupRosterManager: GroupRosterManager

    init {
        cameraCatalog = CameraCatalog(getSystemService(Context.CAMERA_SERVICE) as CameraManager)
        wifiDirectController = WifiDirectController(this)
        groupRosterManager = GroupRosterManager.shared(this)
        channel = MethodChannel(
            messenger,
            "com.adityavarma.phonecam/experimental",
        )
        channel.setMethodCallHandler(::handleCall)
    }

    private fun runOnUiThread(action: () -> Unit) = activity.runOnUiThread(action)
    private fun requestPermissions(permissions: Array<String>, requestCode: Int) =
        activity.requestPermissions(permissions, requestCode)

    fun closeGroup(completed: (Boolean, String) -> Unit) {
        CameraStreamingService.requestStop()
        fun finish(ok: Boolean, message: String) {
            if (ok) GroupRosterManager.closeShared()
            completed(ok, message)
        }
        if (transport == "wifiDirect" && WifiDirectController.snapshot().active) wifiDirectController.leaveOrClose(::finish)
        else finish(true, "Advanced mode stopped")
    }

    private fun handleCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getState" -> {
                val mode = call.argument<String>("mode") ?: "wifi"
                updateRosterContext(mode)
                result.success(CameraStreamingService.snapshot(mode, NetworkAddresses.all()))
            }
            "listCameras" -> thread(name = "PhoneCam-Capabilities", isDaemon = true) {
                try {
                    com.adityavarma.phonecam_link.CameraRuntimeDiagnostics.initialize(applicationContext)
                    val value = listCameras()
                    activity.runOnUiThread { result.success(value) }
                } catch (error: Exception) {
                    activity.runOnUiThread { result.error("camera_capabilities", error.message, null) }
                }
            }
            "start" -> {
                if (CameraStreamingService.isStopping()) {
                    result.error("camera_stopping", "The camera is still stopping. Wait a moment before starting again.", null)
                    return
                }
                @Suppress("UNCHECKED_CAST")
                val arguments = (call.arguments as? Map<String, Any?>).orEmpty()
                if (!hasRequiredPermissions(arguments)) {
                    pendingStart = arguments to result
                    requestPermissions(requiredPermissions(arguments), PERMISSION_REQUEST)
                } else {
                    startCameraService(arguments)
                    result.success(mapOf("ok" to true, "message" to "Camera service starting"))
                }
            }
            "stop" -> {
                val wasRunning = CameraStreamingService.requestStop()
                result.success(
                    mapOf(
                        "ok" to true,
                        "message" to if (wasRunning) {
                            "Camera service stopping"
                        } else {
                            "Camera service is already stopped"
                        },
                    ),
                )
            }
            "setCamera" -> {
                val arguments = (call.arguments as? Map<*, *>)?.entries
                    ?.associate { it.key.toString() to it.value }.orEmpty()
                thread(name = "PhoneCam-CameraSettings", isDaemon = true) {
                    val response = runCatching { CameraStreamingService.applyCameraCommand("setCamera", arguments) }
                        .getOrElse { mapOf("ok" to false, "error" to (it.message ?: "Settings failed")) }
                    runOnUiThread { result.success(response) }
                }
            }
            "setFocusMode" -> {
                sendServiceAction(
                    CameraStreamingService.ACTION_SET_FOCUS,
                    "mode" to call.argument<String>("mode"),
                )
                result.success(mapOf("ok" to true))
            }
            "setStreamConfig" -> {
                val arguments = (call.arguments as? Map<*, *>)?.entries
                    ?.associate { it.key.toString() to it.value }.orEmpty()
                thread(name = "PhoneCam-CameraSettings", isDaemon = true) {
                    val response = runCatching { CameraStreamingService.applyCameraCommand("setStreamConfig", arguments) }
                        .getOrElse { mapOf("ok" to false, "error" to (it.message ?: "Settings failed")) }
                    runOnUiThread { result.success(response) }
                }
            }
            "prepareTransport" -> {
                val mode = call.argument<String>("mode") ?: "wifi"
                when (mode) {
                    "wifiDirect" -> prepareWifiDirect(
                        result,
                        recreate = call.argument<Boolean>("recreate") == true,
                    )
                    else -> result.success(mapOf("ok" to true, "message" to "Transport ready"))
                }
            }
            "scanWifiDirectQr" -> scanWifiDirectQr(result)
            "discoverGroupDevices" -> discoverGroupDevices(call, result)
            "connectGroupDevice" -> connectGroupDevice(call, result)
            "disconnectGroupDevice" -> disconnectGroupDevice(call, result)
            "leaveWifiDirectGroup" -> leaveWifiDirectGroup(result)
            "tapFocus" -> {
                val intent = Intent(this, CameraStreamingService::class.java).apply {
                    action = CameraStreamingService.ACTION_TAP_FOCUS
                    putExtra("x", call.argument<Double>("x") ?: 0.5)
                    putExtra("y", call.argument<Double>("y") ?: 0.5)
                }
                startService(intent)
                result.success(mapOf("ok" to true))
            }
            else -> result.notImplemented()
        }
    }

    fun dispose() {
        channel.setMethodCallHandler(null)
        // The application-scoped roster stays available with the foreground
        // camera after this activity is destroyed. Mode switching closes it.

    }

    private fun updateRosterContext(mode: String = transport): Boolean {
        transport = if (mode == "wifi") "wifi" else "wifiDirect"
        val direct = WifiDirectController.snapshot()
        val context = if (transport == "wifi") NetworkScope.LAN_CONTEXT else if (direct.active) direct.ssid else ""
        groupRosterManager.updateContext(context, transport == "wifiDirect" && direct.role == "androidHost")
        return context.isNotBlank()
    }

    private fun discoverGroupDevices(call: MethodCall, result: MethodChannel.Result) {
        val direct = WifiDirectController.snapshot()
        if (!updateRosterContext(call.argument<String>("mode") ?: transport)) {
            result.success(
                mapOf(
                    "ok" to true,
                    "devices" to emptyList<Map<String, Any>>(),
                    "message" to "Join or create a Wi-Fi Direct group first",
                ),
            )
            return
        }
        thread(name = "PhoneCam-RosterDiscovery", isDaemon = true) {
            val devices = groupRosterManager.discover(
                if (transport == "wifi") NetworkScope.LAN_CONTEXT else direct.ssid,
                transport == "wifiDirect" && direct.role == "androidHost",
            )
            runOnUiThread {
                result.success(mapOf("ok" to true, "devices" to devices))
            }
        }
    }

    private fun connectGroupDevice(call: MethodCall, result: MethodChannel.Result) {
        val address = call.argument<String>("address").orEmpty()
        val deviceId = call.argument<String>("deviceId").orEmpty()
        if (!updateRosterContext(call.argument<String>("mode") ?: transport)) {
            result.error("wifi_direct_inactive", "Join or create a Wi-Fi Direct group first", null)
            return
        }
        if (!CameraStreamingService.isRunning()) {
            result.error("camera_not_running", "Start the camera before connecting a PC", null)
            return
        }
        updateRosterContext()
        if (groupRosterManager.requestStream(address, deviceId, start = true)) {
            result.success(mapOf("ok" to true, "message" to "Connection request sent"))
        } else {
            result.error("invalid_group_device", "That device is not available on the current network. Refresh the device list.", null)
        }
    }

    private fun disconnectGroupDevice(call: MethodCall, result: MethodChannel.Result) {
        val address = call.argument<String>("address").orEmpty()
        val deviceId = call.argument<String>("deviceId").orEmpty()
        val direct = WifiDirectController.snapshot()
        thread(name = "PhoneCam-DisconnectPeer", isDaemon = true) {
            CameraStreamingService.disconnectPeer(address)
            updateRosterContext()
            groupRosterManager.requestStream(address, deviceId, start = false)
            runOnUiThread { result.success(mapOf("ok" to true, "message" to "Stream disconnected")) }
        }
    }

    private fun leaveWifiDirectGroup(result: MethodChannel.Result) {
        CameraStreamingService.requestStop()
        wifiDirectController.leaveOrClose { success, message ->
            groupRosterManager.updateContext("", false)
            runOnUiThread {
                if (success) result.success(mapOf("ok" to true, "message" to message))
                else result.error("wifi_direct_leave_failed", message, null)
            }
        }
    }

    private fun requiredPermissions(arguments: Map<String, Any?>): Array<String> {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.POST_NOTIFICATIONS
        if (arguments["mode"]?.toString() == "wifiDirect") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissions += Manifest.permission.NEARBY_WIFI_DEVICES
            } else {
                permissions += Manifest.permission.ACCESS_FINE_LOCATION
            }
        }
        return permissions.toTypedArray()
    }

    private fun hasRequiredPermissions(arguments: Map<String, Any?>): Boolean =
        requiredPermissions(arguments)
            .filterNot { it == Manifest.permission.POST_NOTIFICATIONS }
            .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        cameraCatalog.invalidate()
        if (requestCode == WIFI_DIRECT_PERMISSION_REQUEST) {
            val pending = pendingWifiDirectResult ?: return
            pendingWifiDirectResult = null
            if (checkSelfPermission(wifiDirectPermission()) == PackageManager.PERMISSION_GRANTED) {
                if (pendingWifiDirectScan) {
                    pendingWifiDirectScan = false
                    startQrScanner(pending)
                } else {
                    wifiDirectController.ensureGroup()
                    pending.success(
                        mapOf("ok" to true, "message" to "Creating Wi-Fi Direct group"),
                    )
                }
            } else {
                pendingWifiDirectScan = false
                pending.error(
                    "wifi_direct_permission",
                    "Nearby Wi-Fi devices permission is required",
                    null,
                )
            }
            return
        }
        if (requestCode != PERMISSION_REQUEST) return
        val pending = pendingStart ?: return
        if (hasRequiredPermissions(pending.first)) {
            pendingStart = null
            startCameraService(pending.first)
            pending.second.success(mapOf("ok" to true, "message" to "Camera service starting"))
        } else {
            pendingStart = null
            pending.second.error("camera_permission", "Camera permission is required", null)
        }
    }

    private fun prepareWifiDirect(result: MethodChannel.Result, recreate: Boolean) {
        val permission = wifiDirectPermission()
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            pendingWifiDirectResult = result
            requestPermissions(arrayOf(permission), WIFI_DIRECT_PERMISSION_REQUEST)
            return
        }
        wifiDirectController.ensureGroup(recreate)
        result.success(
            mapOf(
                "ok" to true,
                "message" to "Creating or refreshing the phone Wi-Fi Direct group",
            ),
        )
    }

    private fun scanWifiDirectQr(result: MethodChannel.Result) {
        val permission = wifiDirectPermission()
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            pendingWifiDirectResult = result
            pendingWifiDirectScan = true
            requestPermissions(arrayOf(permission), WIFI_DIRECT_PERMISSION_REQUEST)
            return
        }
        startQrScanner(result)
    }

    private fun startQrScanner(result: MethodChannel.Result) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        GmsBarcodeScanning.getClient(activity, options).startScan()
            .addOnSuccessListener { barcode ->
                val credentials = parseWifiQr(barcode.rawValue.orEmpty())
                if (credentials == null) {
                    result.error(
                        "invalid_wifi_qr",
                        "Scan the Wi-Fi QR code displayed by PhoneCam Link on the PC",
                        null,
                    )
                    return@addOnSuccessListener
                }
                wifiDirectController.joinPcGroup(
                    credentials.first,
                    credentials.second,
                ) { connected, message ->
                    if (connected) {
                        result.success(mapOf("ok" to true, "message" to message))
                    } else {
                        result.error("wifi_direct_join_failed", message, null)
                    }
                }
            }
            .addOnCanceledListener {
                result.error("scan_cancelled", "Wi-Fi Direct QR scan cancelled", null)
            }
            .addOnFailureListener { error ->
                result.error("qr_scanner_failed", error.message ?: "QR scanner unavailable", null)
            }
    }

    private fun parseWifiQr(raw: String): Pair<String, String>? {
        if (!raw.startsWith("WIFI:")) return null
        val fields = mutableMapOf<String, String>()
        val current = StringBuilder()
        val parts = mutableListOf<String>()
        var escaped = false
        for (character in raw.removePrefix("WIFI:")) {
            if (escaped) {
                current.append(character)
                escaped = false
            } else if (character == '\\') {
                escaped = true
            } else if (character == ';') {
                parts += current.toString()
                current.clear()
            } else {
                current.append(character)
            }
        }
        if (current.isNotEmpty()) parts += current.toString()
        for (part in parts) {
            val separator = part.indexOf(':')
            if (separator > 0) fields[part.substring(0, separator)] = part.substring(separator + 1)
        }
        val type = fields["T"].orEmpty().uppercase()
        val ssid = fields["S"].orEmpty()
        val passphrase = fields["P"].orEmpty()
        if (type !in setOf("WPA", "WPA2") || ssid.isBlank() || passphrase.length !in 8..63) {
            return null
        }
        return ssid to passphrase
    }

    private fun wifiDirectPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }

    private fun startCameraService(arguments: Map<String, Any?>) {
        val directRole = arguments["wifiDirectRole"]?.toString() ?: "androidHost"
        if (arguments["mode"]?.toString() == "wifiDirect" && directRole == "androidHost") {
            wifiDirectController.ensureGroup()
        }
        val intent = Intent(this, CameraStreamingService::class.java).apply {
            action = CameraStreamingService.ACTION_START
            putExtra("cameraId", arguments["cameraId"]?.toString().orEmpty())
            putExtra("width", (arguments["width"] as? Number)?.toInt() ?: 1280)
            putExtra("height", (arguments["height"] as? Number)?.toInt() ?: 720)
            putExtra("bitrate", (arguments["bitrate"] as? Number)?.toInt() ?: 6_000_000)
            putExtra("fps", (arguments["fps"] as? Number)?.toInt() ?: 30)
            putExtra("mode", arguments["mode"]?.toString() ?: "wifi")
            putExtra("wifiDirectRole", directRole)
            putExtra("orientation", arguments["orientation"]?.toString() ?: "landscape")
            putExtra("mirror", arguments["mirror"] as? Boolean ?: false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun sendServiceAction(actionName: String, extra: Pair<String, String?>? = null) {
        val intent = Intent(this, CameraStreamingService::class.java).apply {
            action = actionName
            extra?.second?.let { putExtra(extra.first, it) }
        }
        startService(intent)
    }

    private fun listCameras(): List<Map<String, Any>> {
        return cameraCatalog.choices().map(LensChoice::asMap)
    }

    companion object {
        private const val PERMISSION_REQUEST = 5102
        private const val WIFI_DIRECT_PERMISSION_REQUEST = 5103
    }
}
