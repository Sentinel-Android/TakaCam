package com.adityavarma.phonecam_link

import kotlin.concurrent.thread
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

class MainActivity : FlutterActivity() {
    private var experimental: com.adityavarma.phonecam_link.experimental.ExperimentalBridge? = null
    private lateinit var channel: MethodChannel
    private var pendingStart: Pair<Map<String, Any?>, MethodChannel.Result>? = null
    private var pendingWifiDirectResult: MethodChannel.Result? = null
    private var pendingWifiDirectScan = false
    private var closingWifiDirect = false
    private lateinit var cameraCatalog: CameraCatalog
    private lateinit var wifiDirectController: WifiDirectController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CameraCompatibilityStore.initialize(applicationContext)
        val preferences = getSharedPreferences("phonecam_connection", Context.MODE_PRIVATE)
        experienceEnabled = preferences.getBoolean("advanced", experienceEnabled)
        experienceTransport = preferences.getString("transport", experienceTransport) ?: "wifi"
        cameraCatalog = CameraCatalog(getSystemService(Context.CAMERA_SERVICE) as CameraManager)
        wifiDirectController = WifiDirectController(this)
        if (experienceEnabled) experimental = com.adityavarma.phonecam_link.experimental.ExperimentalBridge(
            this, flutterEngine!!.dartExecutor.binaryMessenger, experienceTransport,
        )
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        registerBrandLinks(this, flutterEngine.dartExecutor.binaryMessenger)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger,"dev.aditusan.takacam/settings").setMethodCallHandler {call,result->
            try {
                val prefs=getSharedPreferences("takacam_appearance",Context.MODE_PRIVATE)
                when(call.method){
                    "getThemeMode"->result.success(prefs.getString("theme","system"))
                    "setThemeMode"->{
                        val mode=call.argument<String>("mode")
                        require(mode in setOf("system","light","dark")){"Choose System, Light or Dark."}
                        check(prefs.edit().putString("theme",mode).commit()){"Could not save the appearance setting."}
                        result.success(null)
                    }
                    else->result.notImplemented()
                }
            }catch(e:Exception){result.error("settings",e.message,null)}
        }
        channel = MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            "com.adityavarma.phonecam/control",
        )
        channel.setMethodCallHandler(::handleCall)
    }

    private fun handleCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getExperience" -> result.success(mapOf("experimental" to (experimental != null), "transport" to experienceTransport))
            "setExperimentalEnabled" -> switchExperience(call.argument<Boolean>("enabled") == true, call.argument<String>("mode") ?: "wifiDirect", result)
            "getState" -> {
                val mode = call.argument<String>("mode") ?: "wifi"
                result.success(CameraStreamingService.snapshot(mode, NetworkAddresses.all()))
            }
            "listCameras" -> thread(name = "PhoneCam-Capabilities", isDaemon = true) {
                try {
                    CameraRuntimeDiagnostics.initialize(applicationContext)
                    val value = listCameras()
                    runOnUiThread { result.success(value) }
                } catch (error: Exception) {
                    runOnUiThread { result.error("camera_capabilities", error.message, null) }
                }
            }
            "start" -> {
                if (closingWifiDirect || CameraStreamingService.isStopping()) {
                    result.error("camera_stopping", "Wait for the camera and group to finish closing", null)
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

    // Allocate the Advanced backend only after opt-in; normal commands keep
    // their separate service and never allocate a roster or multi-viewer sender.
    private fun switchExperience(enabled: Boolean, mode: String, result: MethodChannel.Result) {
        if (enabled == (experimental != null)) {
            rememberExperience(enabled, mode)
            result.success(mapOf("ok" to true))
            return
        }
        CameraStreamingService.requestStop()
        com.adityavarma.phonecam_link.experimental.CameraStreamingService.requestStop()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val deadline = android.os.SystemClock.elapsedRealtime() + 8_000
        fun finishSwitch() {
            rememberExperience(enabled, mode)
            if (enabled) {
                experimental = com.adityavarma.phonecam_link.experimental.ExperimentalBridge(
                    this, flutterEngine!!.dartExecutor.binaryMessenger, experienceTransport,
                )
            } else {
                experimental?.dispose()
                experimental = null
            }
            result.success(mapOf("ok" to true))
        }
        fun closeStableGroup() {
            val direct = WifiDirectController.snapshot()
            if (!direct.active) { finishSwitch(); return }
            if (direct.role == "pcHost") wifiDirectController.releasePcGroupConnection(true)
            else wifiDirectController.removeGroup()
            fun waitForGroup() {
                if (!WifiDirectController.snapshot().active) finishSwitch()
                else if (android.os.SystemClock.elapsedRealtime() >= deadline) {
                    result.error("group_busy", "Could not close the current group. Try again after leaving it.", null)
                } else handler.postDelayed({ waitForGroup() }, 100)
            }
            waitForGroup()
        }
        fun waitForCamera() {
            val stableRunning = CameraStreamingService.snapshot("wifi", emptyMap())["running"] == true
            val experimentalRunning = com.adityavarma.phonecam_link.experimental.CameraStreamingService.isRunning()
            if (stableRunning || experimentalRunning) {
                if (android.os.SystemClock.elapsedRealtime() >= deadline) {
                    result.error("camera_busy", "Wait for the camera to stop before switching modes", null)
                } else handler.postDelayed({ waitForCamera() }, 100)
                return
            }
            if (enabled) closeStableGroup()
            else experimental!!.closeGroup { ok, message ->
                runOnUiThread {
                    if (ok) finishSwitch() else result.error("group_busy", message, null)
                }
            }
        }
        waitForCamera()
    }

    private fun rememberExperience(enabled: Boolean, mode: String) {
        experienceEnabled = enabled
        experienceTransport = if (mode in setOf("wifi", "wifiDirect", "adb")) mode else "wifi"
        getSharedPreferences("phonecam_connection", Context.MODE_PRIVATE).edit()
            .putBoolean("advanced", enabled)
            .putString("transport", experienceTransport).apply()
    }

    override fun onDestroy() {
        experimental?.dispose()
        super.onDestroy()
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

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        cameraCatalog.invalidate()
        if (requestCode == 5102 || requestCode == 5103) {
            experimental?.onRequestPermissionsResult(requestCode, permissions, grantResults)
            return
        }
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
        if (closingWifiDirect) {
            result.error("group_busy", "Wait for the current group to close", null)
            return
        }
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
        if (closingWifiDirect) {
            result.error("group_busy", "Wait for the current group to close", null)
            return
        }
        val permission = wifiDirectPermission()
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            pendingWifiDirectResult = result
            pendingWifiDirectScan = true
            requestPermissions(arrayOf(permission), WIFI_DIRECT_PERMISSION_REQUEST)
            return
        }
        startQrScanner(result)
    }

    private fun leaveWifiDirectGroup(result: MethodChannel.Result) {
        if (closingWifiDirect) {
            result.error("group_busy", "The current group is already closing", null)
            return
        }
        closingWifiDirect = true
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var finished = false
        fun finish(ok: Boolean, message: String) {
            if (finished) return
            finished = true
            closingWifiDirect = false
            if (ok) result.success(mapOf("ok" to true, "message" to message))
            else result.error("wifi_direct_leave_failed", message, null)
        }
        handler.postDelayed({ finish(false, "Could not finish closing the group. Try again.") }, 12_000)
        CameraStreamingService.requestStop()
        fun waitForCamera() {
            if (finished) return
            // runningState becomes false at the start of shutdown. Wait for
            // the service instance to finish too, so its delayed cleanup cannot
            // remove a newly created group or close the next stream's sockets.
            if (CameraStreamingService.isStopping()) {
                handler.postDelayed({ waitForCamera() }, 100)
            } else {
                wifiDirectController.leaveOrClose { ok, message ->
                    handler.post { finish(ok, message) }
                }
            }
        }
        waitForCamera()
    }

    private fun startQrScanner(result: MethodChannel.Result) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { barcode ->
                val credentials = parseWifiQr(barcode.rawValue.orEmpty())
                if (credentials == null) {
                    result.error(
                        "invalid_wifi_qr",
                        "Scan the Wi-Fi QR code displayed by TakaCam on the PC",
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
        private var experienceEnabled = false
        private var experienceTransport = "wifi"
        private const val PERMISSION_REQUEST = 4102
        private const val WIFI_DIRECT_PERMISSION_REQUEST = 4103
    }
}
