package com.adityavarma.phonecam_link

import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaCodec
import android.os.Handler
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.Surface

/** Establish an optical route at an advertised normal rate before creating its high-speed session. */
object CameraHighSpeedLensPrimer {
    fun start(camera: CameraDevice, info: CameraCharacteristics, mode: CameraMode, surface: Surface,
        optics: Map<String, CameraOpticalIdentity.Lens?>, handler: Handler,
        current: () -> Boolean, configure: (CaptureRequest.Builder) -> Unit,
        sessionOpened: (CameraCaptureSession) -> Unit, ready: () -> Unit,
        failed: (String) -> Unit, record: (String, Map<String, Any?>) -> Unit,
        outputConfiguration: OutputConfiguration = OutputConfiguration(surface)) {
        val gate = CameraLensPrimingGate(SystemClock.elapsedRealtime())
        val verifier = CameraOpticalIdentity.Verifier(mode.expectedPhysicalId, optics, true, 1_000)
        var owner: CameraCaptureSession? = null
        fun reject(reason: String) {
            if (current() && gate.fail() == CameraLensPrimingGate.Action.FAIL) {
                record("lensPrimingFailed", mapOf("mode" to mode.asMap(), "reason" to reason))
                failed(reason)
            }
        }
        try {
            val map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: error("No stream configuration map")
            val size = Size(mode.width, mode.height)
            require(map.getOutputSizes(MediaCodec::class.java)?.contains(size) == true) {
                "Normal startup size is not advertised"
            }
            val duration = map.getOutputMinFrameDuration(MediaCodec::class.java, size)
            val normal = CameraModeDiscovery.modes(mode.width, mode.height, duration,
                info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map {
                    CameraModeDiscovery.FpsRange(it.lower, it.upper) }, emptyList())
            val warmup = CameraLensPrimingPolicy.warmup(mode, normal)
                ?: error("No advertised normal startup rate for the selected lens route")
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(surface)
                configure(this)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(warmup.minFps, warmup.fps))
            }
            record("lensPrimingStarted", mapOf("mode" to mode.asMap(), "warmup" to warmup.asMap()) +
                CameraZoomControl.request(builder.build()))
            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (!current()) { session.close(); return }
                    owner = session
                    sessionOpened(session)
                    try {
                        session.setRepeatingRequest(builder.build(), object : CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest,
                                result: TotalCaptureResult) {
                                if (!current() || s !== owner) return
                                val actual = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
                                val evidence = verifier.observe(actual, result.get(CaptureResult.LENS_FOCAL_LENGTH),
                                    result.get(CaptureResult.LENS_APERTURE), SystemClock.elapsedRealtime())
                                when (gate.observe(evidence.verified, evidence.mismatch, SystemClock.elapsedRealtime())) {
                                    CameraLensPrimingGate.Action.CLOSE -> {
                                        record("lensPrimingVerified", mapOf("mode" to mode.asMap(),
                                            "verifiedPhysicalId" to evidence.matchedPhysicalId,
                                            "method" to evidence.method) + CameraZoomControl.evidence(request, result))
                                        runCatching { session.stopRepeating() }
                                        session.close()
                                    }
                                    CameraLensPrimingGate.Action.FAIL -> {
                                        record("lensPrimingFailed", mapOf("mode" to mode.asMap(),
                                            "matchedPhysicalId" to evidence.matchedPhysicalId,
                                            "method" to evidence.method) + CameraZoomControl.evidence(request, result))
                                        failed("Requested physical lens was not established before high-speed capture")
                                    }
                                    else -> Unit
                                }
                            }
                        }, handler)
                    } catch (error: Exception) { reject("Lens startup request failed: ${error.message}") }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    session.close()
                    reject("Camera rejected normal lens startup session")
                }
                override fun onClosed(session: CameraCaptureSession) {
                    if (!current() || session !== owner) return
                    when (gate.closed()) {
                        CameraLensPrimingGate.Action.START_HIGH_SPEED -> ready()
                        CameraLensPrimingGate.Action.FAIL -> failed("Lens startup session closed before verification")
                        else -> Unit
                    }
                }
            }
            val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                listOf(outputConfiguration), java.util.concurrent.Executor { handler.post(it) }, callback)
            CameraSessionCapabilities.parameters(info, builder, warmup, config)
            camera.createCaptureSession(config)
            handler.postDelayed({
                if (current() && gate.timeout(SystemClock.elapsedRealtime()) == CameraLensPrimingGate.Action.FAIL) {
                    record("lensPrimingFailed", mapOf("mode" to mode.asMap(), "reason" to "startup timeout"))
                    failed("Physical lens startup timed out")
                }
            }, 2_000)
        } catch (error: Exception) { reject("Lens startup failed: ${error.message}") }
    }
}
