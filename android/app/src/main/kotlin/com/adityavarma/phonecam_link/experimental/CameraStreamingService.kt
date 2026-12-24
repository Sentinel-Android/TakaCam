package com.adityavarma.phonecam_link.experimental

import com.adityavarma.phonecam_link.R
import com.adityavarma.phonecam_link.MainActivity
import com.adityavarma.phonecam_link.CameraHighSpeedLensPrimer
import com.adityavarma.phonecam_link.CameraZoomControl
import com.adityavarma.phonecam_link.CameraOpticalIdentity
import com.adityavarma.phonecam_link.CameraCaptureCallbackGuard
import com.adityavarma.phonecam_link.CameraCaptureRecipe
import com.adityavarma.phonecam_link.CameraLensIdentity
import com.adityavarma.phonecam_link.CameraRuntimeDiagnostics
import com.adityavarma.phonecam_link.CameraFrameRateCheck
import com.adityavarma.phonecam_link.CameraSessionCapabilities
import com.adityavarma.phonecam_link.CameraEncoder
import com.adityavarma.phonecam_link.CameraCommandReply
import com.adityavarma.phonecam_link.CameraReopenGate
import com.adityavarma.phonecam_link.CameraRecovery
import com.adityavarma.phonecam_link.CameraHighSpeedRecovery
import com.adityavarma.phonecam_link.CameraMode
import com.adityavarma.phonecam_link.CameraModePolicy
import com.adityavarma.phonecam_link.CameraCatalog
import com.adityavarma.phonecam_link.LensChoice
import com.adityavarma.phonecam_link.NetworkAddresses

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Looper
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class CameraStreamingService : Service() {
    private lateinit var cameraManager: CameraManager
    private lateinit var cameraThread: HandlerThread
    private lateinit var cameraHandler: Handler

    private var cameraDevice: CameraDevice? = null
    private val closingCameras = java.util.Collections.synchronizedMap(
        java.util.IdentityHashMap<CameraDevice, CountDownLatch>())
    private var captureSession: CameraCaptureSession? = null
    private var captureBuilder: CaptureRequest.Builder? = null
    @Volatile private var encoder: MediaCodec? = null
    private var encoderSurface: Surface? = null
    private var drainThread: Thread? = null
    private var controlThread: Thread? = null
    private var videoThread: Thread? = null
    private var discoveryThread: Thread? = null
    private var controlServer: ServerSocket? = null
    private var videoServer: ServerSocket? = null
    private var discoverySocket: DatagramSocket? = null
    private val serviceId = java.util.UUID.randomUUID().toString()
    private val serviceRunning = AtomicBoolean(false)
    private val shutdownStarted = AtomicBoolean(false)
    private val pipelineLock = Any()
    private val clientAttachLock = Any()
    private val pendingCodecReleases = java.util.concurrent.atomic.AtomicInteger(0)
    private val videoClients = ConcurrentHashMap<String, VideoClient>()
    private val blockedPeers = ConcurrentHashMap.newKeySet<String>()
    private val controlClients = ConcurrentHashMap<String, Socket>()
    private val controlConnections = ControlConnections()

    private lateinit var cameraCatalog: CameraCatalog
    private lateinit var wifiDirectController: WifiDirectController
    private var selectionId = ""
    private var cameraId = ""
    private var zoomRatio = 1f
    private var physicalCameraId: String? = null
    private var activeChoice: LensChoice? = null
    private var captureMode: CameraMode? = null
    private var activeEncoderPlan: CameraEncoder.Plan? = null
    @Volatile private var cameraFrameDurationNs=0L
    @Volatile private var sensorTimingIsExact=false
    @Volatile private var lensPriming=false
    @Volatile private var lensPrimed=false
    @Volatile private var routeIdentityVerified=true
    private var routeIdentityRejected=false
    private var lensVerification=CameraOpticalIdentity.Verifier(null,emptyMap(),false)
    private var lastTimingUpdateMs=0L
    private val startupCaptureStarts=java.util.concurrent.atomic.AtomicLong()
    private val startupCaptureResults=java.util.concurrent.atomic.AtomicLong()
    private val startupCaptureFailures=java.util.concurrent.atomic.AtomicLong()
    private val startupEncodedFrames=java.util.concurrent.atomic.AtomicLong()
    private val reopenGate=CameraReopenGate()
    private val diagnosticExperience="Advanced"
    private fun captureTimingCallback(owner: CameraCaptureSession,generation: Int): CameraCaptureSession.CaptureCallback {
        val ownership=CameraCaptureCallbackGuard(owner,owner.device,generation,
            owner is CameraConstrainedHighSpeedCaptureSession)
        val verification=lensVerification
        val compatibilityScope=com.adityavarma.phonecam_link.CameraCompatibilityStore.scope()
        return object: CameraCaptureSession.CaptureCallback() {
            private fun current(session: CameraCaptureSession)=ownership.accepts(
                serviceRunning.get() && !shutdownStarted.get(),pipelineGeneration,captureSession,cameraDevice,
                session,session.device)
            override fun onCaptureStarted(session: CameraCaptureSession,request: CaptureRequest,
                timestamp: Long,frameNumber: Long) {
                if(current(session)) startupCaptureStarts.incrementAndGet()
            }
            override fun onCaptureFailed(session: CameraCaptureSession,request: CaptureRequest,
                failure: android.hardware.camera2.CaptureFailure) {
                if(!current(session)) return
                val count=startupCaptureFailures.incrementAndGet()
                if(count<=4) CameraRuntimeDiagnostics.record(diagnosticExperience,"captureFailed",mapOf(
                    "mode" to captureMode?.asMap(),"failureReason" to failure.reason,
                    "imageCaptured" to failure.wasImageCaptured(),"frameNumber" to failure.frameNumber))
            }
            override fun onCaptureCompleted(session: CameraCaptureSession,request: CaptureRequest,
                result: android.hardware.camera2.TotalCaptureResult) {
                if(!current(session)) return
                val resultCount=startupCaptureResults.incrementAndGet()
                val expected=captureMode?.expectedPhysicalId
                val actual=if(Build.VERSION.SDK_INT>=29) result.get(android.hardware.camera2.CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) else null
                val focal=result.get(android.hardware.camera2.CaptureResult.LENS_FOCAL_LENGTH)
                val aperture=result.get(android.hardware.camera2.CaptureResult.LENS_APERTURE)
                val evidence=verification.observe(actual,focal,aperture,android.os.SystemClock.elapsedRealtime())
                val wasVerified=routeIdentityVerified
                routeIdentityVerified=evidence.verified
                if(resultCount==1L) CameraRuntimeDiagnostics.record(diagnosticExperience,"firstCaptureResult",mapOf(
                    "mode" to captureMode?.asMap(),"actualPhysicalId" to actual,
                    "resultKeys" to result.keys.map { it.name },
                    "focalLengthMm" to focal,"aperture" to aperture,
                    "lensPoseTranslation" to result.get(android.hardware.camera2.CaptureResult.LENS_POSE_TRANSLATION)?.toList(),
                    "configuredSessionClass" to owner.javaClass.name,"callbackSessionClass" to session.javaClass.name,
                    "callbackMatchesConfiguredSession" to (session === owner)) + CameraZoomControl.evidence(request, result))
                CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf(
                    "expectedPhysicalId" to expected,"actualPhysicalId" to actual,
                    "opticallyMatchedPhysicalId" to evidence.matchedPhysicalId.takeIf { actual==null },
                    "verifiedPhysicalId" to evidence.matchedPhysicalId.takeIf { evidence.verified },
                    "lensVerificationMethod" to evidence.method,"opticalStableSamples" to evidence.stableSamples,
                    "focalLengthMm" to focal,"aperture" to aperture))
                if(expected!=null && !routeIdentityRejected &&
                    (evidence.mismatch || (wasVerified && !evidence.verified && pipelineReady.get()))) {
                    routeIdentityRejected=true
                    pipelineReady.set(false)
                    if (evidence.mismatch) activeChoice?.let { choice -> captureMode?.let { selected ->
                        activeEncoderPlan?.let { plan -> com.adityavarma.phonecam_link.CameraCompatibilityStore.record(choice.id, selected, plan,
                            "wrong_lens", null, "Live stream detected a different physical lens", diagnosticExperience, compatibilityScope) }
                    } }
                    onConfigurationRejected(generation,"Selected lens $expected; ${evidence.method}: ${evidence.matchedPhysicalId ?: "unavailable"}")
                    return
                }
                val physical=if(Build.VERSION.SDK_INT>=28) (physicalCameraId ?: expected)?.let { result.physicalCameraResults[it] } else null
                val timing=physical ?: result
                sensorTimingIsExact=physicalCameraId==null || physical!=null
                timing.get(android.hardware.camera2.CaptureResult.SENSOR_FRAME_DURATION)?.let {
                    if(it>0L) cameraFrameDurationNs=it
                }
                val now=android.os.SystemClock.elapsedRealtime()
                if(now-lastTimingUpdateMs<500) return
                lastTimingUpdateMs=now
                CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf(
                    "routeCameraId" to cameraId,"physicalCameraId" to physicalCameraId,
                    "timingSource" to if(physical!=null) "physical result" else "device result",
                    "sensorFrameDurationNs" to cameraFrameDurationNs,
                    "sensorFps" to if(cameraFrameDurationNs>0) 1_000_000_000.0/cameraFrameDurationNs else null,
                    "exposureNs" to timing.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME),
                    "aeState" to timing.get(android.hardware.camera2.CaptureResult.CONTROL_AE_STATE)) +
                    CameraZoomControl.evidence(request, result) + startupMeasurements())
            }
        }
    }
    @Volatile private var pipelineGeneration = 0
    private data class Configuration(val choice: LensChoice, val mode: CameraMode,
        val bitrate: Int, val orientation: String, val mirror: Boolean,
        val encoderPlan: CameraEncoder.Plan?)
    private val recovery = CameraRecovery<Configuration>()
    private val highSpeedRecovery = CameraHighSpeedRecovery()
    private val firstFramePending = AtomicBoolean(false)
    private val pipelineReady = AtomicBoolean(false)
    private var recoveryMessage: String? = null
    private var settingsNotice = ""

    private var width = 1280
    private var height = 720
    private var fps = 30
    private var bitrate = 6_000_000
    private var mode = "wifi"
    private var wifiDirectRole = "androidHost"
    private var orientation = "landscape"
    private var mirror = false
    private var focusMode = "continuous"
    @Volatile private var codecConfig: ByteArray? = null
    private var frameCount = 0L
    private var byteCount = 0L
    private var rateStartMs = 0L
    @Volatile private var lastEncodedFrameMs = 0L
    private var encoderRecoveryAttempts = 0

    private data class EncodedFrame(
        val data: ByteArray,
        val timestampUs: Long,
        val flags: Int,
    )

    private data class VideoClient(
        val address: String,
        val socket: Socket,
        val output: DataOutputStream,
        val queue: LinkedBlockingDeque<EncodedFrame> = LinkedBlockingDeque(6),
        val awaitingKeyFrame: AtomicBoolean = AtomicBoolean(true),
        @Volatile var senderThread: Thread? = null,
    )

    override fun onCreate() {
        super.onCreate()
        instance = this
        CameraRuntimeDiagnostics.initialize(applicationContext)
        com.adityavarma.phonecam_link.CameraCompatibilityStore.initialize(applicationContext)
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        cameraCatalog = CameraCatalog(cameraManager)
        wifiDirectController = WifiDirectController(this)
        cameraThread = HandlerThread("PhoneCam-Camera").also { it.start() }
        cameraHandler = Handler(cameraThread.looper)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startStreaming(intent)
            ACTION_STOP -> stopSelfSafely()
            ACTION_DISCONNECT_PEER -> intent.getStringExtra("address")?.let(::closeVideoClient)
            ACTION_SET_CAMERA -> intent.getStringExtra("cameraId")?.let(::switchCamera)
            ACTION_SET_FOCUS -> setFocusMode(intent.getStringExtra("mode") ?: "continuous")
            ACTION_SET_STREAM_CONFIG -> reconfigureStream(
                intent.getIntExtra("width", width),
                intent.getIntExtra("height", height),
                intent.getIntExtra("fps", fps),
                intent.getIntExtra("bitrate", bitrate),
                intent.getStringExtra("orientation") ?: orientation,
                intent.getBooleanExtra("mirror", mirror),
            )
            ACTION_TAP_FOCUS -> tapFocus(
                intent.getDoubleExtra("x", 0.5),
                intent.getDoubleExtra("y", 0.5),
            )
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (shutdownStarted.compareAndSet(false, true)) {
            serviceRunning.set(false)
            shutdownResources()
        }
        instance = null
        stateLock.run {
            synchronized(this) {
                runningState = false
                configuringState = false
                connectedState = false
                statusState = "Ready"
                connectedClientsState.clear()
            }
        }
        super.onDestroy()
    }

    private fun startStreaming(intent: Intent) {
        if (shutdownStarted.get()) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            setStatus("Camera permission missing")
            stopSelf()
            return
        }
        encoderRecoveryAttempts = 0
        pipelineReady.set(false)
        cameraCatalog.resetRejected()
        recovery.begin()
        highSpeedRecovery.reset()
        reopenGate.reset()
        recoveryMessage = null
        cameraCatalog.beginCaptureSession()
        startForeground(NOTIFICATION_ID, notification("Checking camera capabilities…"))

        val requestedSelection = intent.getStringExtra("cameraId").orEmpty()
        width = intent.getIntExtra("width", 1280)
        height = intent.getIntExtra("height", 720)
        bitrate = intent.getIntExtra("bitrate", 6_000_000).coerceIn(500_000, 100_000_000)
        fps = intent.getIntExtra("fps", 30)
        mode = intent.getStringExtra("mode") ?: "wifi"
        wifiDirectRole = intent.getStringExtra("wifiDirectRole") ?: "androidHost"
        orientation = normalizeOrientation(intent.getStringExtra("orientation"))
        mirror = intent.getBooleanExtra("mirror", false)

        val choice = cameraCatalog.resolve(requestedSelection) ?: cameraCatalog.preferred()
        if (choice == null) {
            setStatus("No Camera2 camera is available")
            stopSelf()
            return
        }
        val supported = cameraCatalog.select(choice, width, height, fps, bitrate = bitrate)
        if (supported == null) {
            setStatus("No supported H.264 video modes exposed for ${choice.name}")
            stopSelf()
            return
        }
        if (CameraEncoder.select(supported.width, supported.height, supported.fps, bitrate) == null) {
            setStatus("Selected H.264 bitrate is unsupported for this video mode")
            stopSelf()
            return
        }
        applyChoice(choice)
        applyMode(supported)
        updateNotification("Starting camera…")
        serviceRunning.compareAndSet(false, true)
        restartTransport()
        setState(running = true, camera = selectionId, status = "Starting camera")
        cameraHandler.post {
            closePipeline()
            openPipeline()
        }
    }

    private fun openPipeline() = synchronized(pipelineLock) {
        if (!serviceRunning.get()) return@synchronized
        val generation = pipelineGeneration
        var selectedEncoderPlan: CameraEncoder.Plan? = null
        var encoderStarted = false
        try {
            val recipe=activeChoice
            val recipeValid=recipe!=null && CameraCaptureRecipe.valid(selectionId,recipe.id,recipe.modes,
                captureMode,width,height,fps)
            if(!recipeValid) CameraRuntimeDiagnostics.record(diagnosticExperience,"recipeRejected",mapOf(
                "selectionId" to selectionId,"choiceId" to recipe?.id,"mode" to captureMode?.asMap(),
                "dimensions" to "$width/$height/$fps","availableVariants" to recipe?.modes?.map { it.variant }))
            check(recipeValid) { "Selected capture recipe is inconsistent" }
            // Probe the known route before creating a codec. A temporarily absent device is
            // not evidence that this recipe (or any lower FPS recipe) is unsupported.
            cameraUnavailableReason()?.let {
                onCameraUnavailable(generation,it)
                return@synchronized
            }
            val encoderPlan = CameraEncoder.select(width, height, fps, bitrate)
                ?: error("No H.264 encoder supports ${profileLabel()} at $bitrate bits/s")
            selectedEncoderPlan = encoderPlan
            activeEncoderPlan = encoderPlan
            firstFramePending.set(true)
            cameraFrameDurationNs=0L
            sensorTimingIsExact=false
            lensPriming=captureMode?.primePhysicalLens==true
            lensPrimed=false
            routeIdentityVerified=captureMode?.expectedPhysicalId==null
            routeIdentityRejected=false
            val allowOptical=captureMode?.highSpeed==true && physicalCameraId==null && captureMode?.expectedPhysicalId!=null
            val optics=if(allowOptical) cameraCatalog.physicalOptics(cameraId) else emptyMap()
            lensVerification=CameraOpticalIdentity.Verifier(captureMode?.expectedPhysicalId,optics,allowOptical,
                initialSettlingMs=if(captureMode?.routeZoomRatio!=null) 500 else 0)
            startupCaptureStarts.set(0);startupCaptureResults.set(0)
            startupCaptureFailures.set(0);startupEncodedFrames.set(0)
            lastTimingUpdateMs=0L
            CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf("mode" to captureMode?.asMap(),
                "requestedFps" to fps,"sensorFps" to null,"verifiedEncoderFps" to null,"rejectedEncoderFps" to null,
                "expectedPhysicalId" to captureMode?.expectedPhysicalId,"actualPhysicalId" to null,
                "sensorFrameDurationNs" to null,"timingSource" to null,"measuredEncoderFps" to null,
                "requestedBitrateBps" to bitrate,"encodedBitrateBps" to null,
                "encodedBitrateWindowMs" to null,"encoderOutputWidth" to null,"encoderOutputHeight" to null,
                "encoderOutputBitrateBps" to null,
                "encodedRateStatus" to "WAITING","opticallyMatchedPhysicalId" to null,
                "verifiedPhysicalId" to null,"lensVerificationMethod" to "pending",
                "opticalStableSamples" to 0,"focalLengthMm" to null,"aperture" to null)+startupMeasurements())
            CameraRuntimeDiagnostics.record(diagnosticExperience,"attempt",mapOf(
                "lensId" to selectionId,"mode" to captureMode?.asMap(),"bitrate" to bitrate,
                "encoder" to encoderPlan.name,"bitrateMode" to encoderPlan.bitrateMode,
                "encoderRateAdvertised" to encoderPlan.rateAdvertised,
                "opticalVerificationCandidates" to optics.mapValues { (_,lens) -> lens?.let {
                    mapOf("focalLengthsMm" to it.focalLengthsMm,"apertures" to it.apertures) } }))
            val format = CameraEncoder.format(encoderPlan, width, height, fps)
            val codec = MediaCodec.createByCodecName(encoderPlan.name)
            encoder = codec
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoderSurface = codec.createInputSurface()
            codec.start()
            encoderStarted = true
            if (!serviceRunning.get()) {
                closePipeline()
                return@synchronized
            }
            startDrainLoop()
            openCamera()
            cameraHandler.postDelayed({
                if (serviceRunning.get() && generation == pipelineGeneration && firstFramePending.get()) {
                    CameraRuntimeDiagnostics.update(diagnosticExperience,startupMeasurements())
                    val reason=when {
                        startupEncodedFrames.get()==0L -> "Camera produced no encoded video frames"
                        !routeIdentityVerified -> "Video output received but selected physical lens was not verified"
                        else -> "Camera video rate was not verified"
                    }
                    onConfigurationRejected(generation,reason)
                }
            }, 8_000)
        } catch (error: Exception) {
            if(encoderStarted && transientCameraException(error)) {
                onCameraUnavailable(generation,"Camera temporarily unavailable: ${error.message}")
                return@synchronized
            }
            if (!encoderStarted) selectedEncoderPlan?.let { CameraEncoder.reject(width, height, fps, bitrate, it) }
            onConfigurationRejected(generation,
                "Camera/encoder start failed: ${error.message ?: error.javaClass.simpleName}",
                rejectCameraMode = encoderStarted || selectedEncoderPlan == null)
        }
    }

    private fun openCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val generation = pipelineGeneration
        try {
        cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!serviceRunning.get() || generation != pipelineGeneration) {
                    camera.close()
                    return
                }
                cameraDevice = camera
                val choice=activeChoice
                val selected=captureMode
                val surface=encoderSurface
                if(choice!=null && selected!=null && surface!=null) {
                    val added=runCatching { CameraSessionCapabilities.openedModes(camera,cameraManager,selected,surface) }.getOrDefault(emptyList())
                    cameraCatalog.registerOpenedModes(choice,added)
                    // Preserve the selected recipe even if live enumeration changes.
                    activeChoice=choice.copy(modes=(choice.modes+added).distinctBy { it.variant })
                }
                createCaptureSession(camera)
            }

            override fun onClosed(camera: CameraDevice) {
                closingCameras.remove(camera)?.countDown()
            }

            override fun onDisconnected(camera: CameraDevice) {
                if (serviceRunning.get() && generation == pipelineGeneration) {
                    // onError can precede onOpened. Retain ownership so close completion
                    // is registered before close(), rather than missing an early callback.
                    cameraDevice = camera
                    onCameraUnavailable(generation,"Camera disconnected")
                } else camera.close()
            }

            override fun onError(camera: CameraDevice, error: Int) {
                if (serviceRunning.get() && generation == pipelineGeneration) {
                    // onError can precede onOpened. Retain ownership so close completion
                    // is registered before close(), rather than missing an early callback.
                    cameraDevice = camera
                    if(error==CameraDevice.StateCallback.ERROR_CAMERA_DISABLED) {
                        stopCaptureAfterCameraFailure("Camera disabled by device policy")
                    } else if(error==CameraDevice.StateCallback.ERROR_CAMERA_DEVICE && (captureSession!=null || lensPrimed)) {
                        // This configured recipe failed, but the HAL needs time before another open.
                        reopenGate.coolDown(android.os.SystemClock.elapsedRealtime())
                        onConfigurationRejected(generation,"Camera error $error",checkAvailability=false, deviceError=true)
                    } else onCameraUnavailable(generation,"Camera open failed with error $error")
                } else camera.close()
            }
        }, cameraHandler)
        } catch(error: CameraAccessException) {
            if(error.reason==CameraAccessException.CAMERA_DISABLED)
                stopCaptureAfterCameraFailure("Camera disabled by device policy")
            else onCameraUnavailable(generation,"Camera open temporarily unavailable: ${error.message}")
        } catch(error: IllegalArgumentException) {
            // The validated route was discovered earlier. CameraManager may drop it during HAL reset.
            val unavailable=cameraUnavailableReason()
            if(unavailable!=null) onCameraUnavailable(generation,unavailable)
            else throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun createCaptureSession(camera: CameraDevice, primed: Boolean = false) {
        val surface = encoderSurface ?: return
        val generation = pipelineGeneration
        val selectedMode = captureMode ?: return
        if (selectedMode.primePhysicalLens && !primed) {
            CameraHighSpeedLensPrimer.start(camera, cameraManager.getCameraCharacteristics(cameraId),
                selectedMode, surface, cameraCatalog.physicalOptics(cameraId), cameraHandler,
                current = { serviceRunning.get() && !shutdownStarted.get() &&
                    generation == pipelineGeneration && cameraDevice === camera },
                configure = { builder ->
                    applyAutomaticCameraControls(builder)
                    applyZoom(builder)
                    applyFocusMode(builder)
                },
                sessionOpened = { session -> captureSession = session },
                ready = {
                    captureSession = null
                    lensPrimed = true
                    // Normal startup frames are withheld from the FPS verifier and clients.
                    lensPriming = false
                    createCaptureSession(camera, primed = true)
                },
                failed = { reason -> onConfigurationRejected(generation, reason) },
                record = { event, values -> CameraRuntimeDiagnostics.record(diagnosticExperience, event, values) })
            return
        }
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!serviceRunning.get() || cameraDevice !== camera || generation != pipelineGeneration) {
                    session.close()
                    return
                }
                try {
                captureSession = session
                CameraRuntimeDiagnostics.record(diagnosticExperience,"sessionConfigured",mapOf(
                    "mode" to selectedMode.asMap(),"constrainedHighSpeed" to (session is CameraConstrainedHighSpeedCaptureSession)))
                captureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                    addTarget(surface)
                    applyAutomaticCameraControls(this)
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(selectedMode.minFps, selectedMode.fps))
                    applyZoom(this)
                    applyFocusMode(this)
                }
                applyRepeatingRequest()
                setState(running = true, camera = selectionId, status = "Waiting for camera frames…")
                updateNotification("Streaming $width×$height at $fps fps")
                } catch (error: Exception) {
                    session.close()
                    onConfigurationRejected(generation, "Camera request failed: ${error.message}")
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                onConfigurationRejected(generation, "Camera rejected the requested video mode")
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val output = OutputConfiguration(surface).apply {
                    physicalCameraId?.let { setPhysicalCameraId(it) }
                    if (!selectedMode.highSpeed) CameraSessionCapabilities.output(cameraManager, cameraId, this)
                }
                val config = SessionConfiguration(
                    if (selectedMode.highSpeed) SessionConfiguration.SESSION_HIGH_SPEED
                    else SessionConfiguration.SESSION_REGULAR,
                    listOf(output), java.util.concurrent.Executor { cameraHandler.post(it) }, callback,
                )
                CameraSessionCapabilities.parameters(cameraManager.getCameraCharacteristics(cameraId),
                    camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        applyAutomaticCameraControls(this)
                        applyZoom(this)
                        applyFocusMode(this)
                    }, selectedMode, config)
                camera.createCaptureSession(config)
            } else if (selectedMode.highSpeed) {
                camera.createConstrainedHighSpeedCaptureSession(listOf(surface), callback, cameraHandler)
            } else {
                camera.createCaptureSession(listOf(surface), callback, cameraHandler)
            }
        } catch (error: Exception) {
            onConfigurationRejected(generation, "Camera configuration failed: ${error.message}")
        }
    }

    private fun configuration(): Configuration? {
        val choice = activeChoice ?: return null
        val mode = captureMode ?: return null
        return Configuration(choice, mode, bitrate, orientation, mirror, activeEncoderPlan)
    }

    private fun startupMeasurements(): Map<String,Any?> = mapOf(
        "captureStartedCount" to startupCaptureStarts.get(),"captureResultCount" to startupCaptureResults.get(),
        "captureFailureCount" to startupCaptureFailures.get(),"encodedFrameCount" to startupEncodedFrames.get(),
        "routeIdentityVerified" to routeIdentityVerified)

    private fun cameraUnavailableReason(): String? = try {
        if(cameraId !in cameraManager.cameraIdList) "Selected camera $cameraId is temporarily absent"
        else {
            cameraManager.getCameraCharacteristics(cameraId)
            physicalCameraId?.let { cameraManager.getCameraCharacteristics(it) }
            null
        }
    } catch(error: CameraAccessException) {
        "Selected camera metadata temporarily unavailable: ${error.message}"
    } catch(error: IllegalArgumentException) {
        "Selected camera metadata temporarily unavailable: ${error.message}"
    }

    private fun transientCameraException(error: Exception): Boolean =
        (error is CameraAccessException && error.reason!=CameraAccessException.CAMERA_DISABLED) ||
            (error is IllegalArgumentException && cameraUnavailableReason()!=null)

    private fun stopCaptureAfterCameraFailure(reason: String) {
        pipelineReady.set(false)
        closeAllVideoClients()
        closePipeline()
        recovery.abandon()
        settingsNotice="$reason. Stop and restart the camera to retry."
        setStatus(settingsNotice)
    }

    private fun onCameraUnavailable(generation: Int,reason: String) {
        cameraHandler.post {
            if(!serviceRunning.get() || generation!=pipelineGeneration || shutdownStarted.get()) return@post
            val delay=reopenGate.unavailable(android.os.SystemClock.elapsedRealtime())
            CameraRuntimeDiagnostics.update(diagnosticExperience,startupMeasurements())
            CameraRuntimeDiagnostics.record(diagnosticExperience,"cameraUnavailable",mapOf(
                "reason" to reason,"mode" to captureMode?.asMap(),"retryDelayMs" to delay,
                "modeRejected" to false)+CameraRuntimeDiagnostics.measurements(diagnosticExperience))
            if(delay==null) {
                stopCaptureAfterCameraFailure("Camera did not become available within 20 seconds")
                return@post
            }
            // Keep the exact chosen lens, mode, bitrate, and mode-retry budget while hardware resets.
            recovery.waiting()
            pipelineReady.set(false)
            closeAllVideoClients()
            closePipeline()
            setStatus("Waiting for camera recovery: ${profileLabel()}…")
            postOpenPipeline()
        }
    }

    private fun onConfigurationRejected(generation: Int, reason: String, rejectCameraMode: Boolean = true,
        checkAvailability: Boolean = true, deviceError: Boolean = false) {
        cameraHandler.post {
            if (!serviceRunning.get() || generation != pipelineGeneration || shutdownStarted.get()) return@post
            if(checkAvailability) cameraUnavailableReason()?.let {
                onCameraUnavailable(generation,it)
                return@post
            }
            val failed = configuration() ?: return@post
            CameraRuntimeDiagnostics.record(diagnosticExperience,"rejected",mapOf(
                "reason" to reason,"mode" to failed.mode.asMap(),"encoder" to failed.encoderPlan?.name,
                "rejectCameraMode" to rejectCameraMode)+CameraRuntimeDiagnostics.measurements(diagnosticExperience)+startupMeasurements())
            if (deviceError) highSpeedRecovery.deviceError(failed.choice.id, failed.mode)
            if (rejectCameraMode) cameraCatalog.reject(failed.choice, failed.mode)
            // The selected recipe remains authoritative during recovery; live enumeration
            // is not a prerequisite for restarting the same lens/configuration.
            val refreshed = failed.choice
            val candidates = refreshed.modes.filter {
                !cameraCatalog.wasRejected(failed.choice, it) && highSpeedRecovery.allows(failed.choice.id, it) &&
                    CameraEncoder.select(it.width, it.height, it.fps, bitrate) != null
            }
            val nextMode = cameraCatalog.selectFrom(failed.choice, candidates, width, height, fps, bitrate)
            val fallback = if (nextMode != null)
                failed.copy(choice = refreshed, mode = nextMode) else null
            val next = recovery.failed(fallback) { it.choice.id == failed.choice.id &&
                highSpeedRecovery.allows(it.choice.id, it.mode) }
            pipelineReady.set(false)
            closeAllVideoClients()
            closePipeline()
            val config = next.configuration
            if (config == null) {
                settingsNotice = "$reason. Capture stopped on the selected lens; choose another setting."
                setStatus("$reason. Could not restore capture; select another setting or restart the camera.")
                return@post
            }
            if (next.restoring) {
                cameraCatalog.restore(config.choice, config.mode)
                config.encoderPlan?.let { CameraEncoder.restore(config.mode.width, config.mode.height,
                    config.mode.fps, config.bitrate, it) }
            }
            applyChoice(config.choice)
            applyMode(config.mode)
            bitrate = config.bitrate
            orientation = config.orientation
            mirror = config.mirror
            recoveryMessage = if (next.restoring) "Previous working settings restored after: $reason"
                else "Adjusted to ${profileLabel()} after: $reason"
            setState(camera = selectionId, status = "Recovering ${profileLabel()}…")
            postOpenPipeline()
        }
    }

    private fun onFirstVideoFrame(expected: MediaCodec, generation: Int) {
        cameraHandler.post {
            if (!serviceRunning.get() || encoder !== expected || generation != pipelineGeneration || !routeIdentityVerified) return@post
            configuration()?.let { recovery.succeeded(it); cameraCatalog.verify(it.choice,it.mode) }
            reopenGate.reset()
            settingsNotice = recoveryMessage.orEmpty()
            CameraRuntimeDiagnostics.record(diagnosticExperience,"ready",mapOf("mode" to captureMode?.asMap(),"notice" to settingsNotice)+CameraRuntimeDiagnostics.measurements(diagnosticExperience))
            pipelineReady.set(true)
            setState(running = true, camera = selectionId, status = recoveryMessage ?: "Camera ready")
            recoveryMessage = null
        }
    }

    private fun applyRepeatingRequest() {
        val session = captureSession ?: return
        val builder = captureBuilder ?: return
        // Bind callbacks to this configured owner and pipeline generation. Android's
        // high-speed wrapper forwards capture events with a different inner session.
        val timingCallback=captureTimingCallback(session,pipelineGeneration)
        if (session is CameraConstrainedHighSpeedCaptureSession) {
            val requests = session.createHighSpeedRequestList(builder.build())
            CameraRuntimeDiagnostics.record(diagnosticExperience, "highSpeedRequestBatch", mapOf(
                "mode" to captureMode?.asMap(), "requests" to requests.size,
                "controls" to requests.map { CameraZoomControl.request(it) }.distinct()))
            session.setRepeatingBurst(requests, timingCallback, cameraHandler)
        } else {
            session.setRepeatingRequest(builder.build(), timingCallback, cameraHandler)
        }
    }

    private fun applyAutomaticCameraControls(builder: CaptureRequest.Builder) {
        val characteristics = cameraManager.getCameraCharacteristics(physicalCameraId ?: cameraId)
        val controlModes = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_MODES)
            ?: intArrayOf()
        if (CaptureRequest.CONTROL_MODE_AUTO in controlModes) {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        }
        val aeModes = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
            ?: intArrayOf()
        if (CaptureRequest.CONTROL_AE_MODE_ON in aeModes) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
        val awbModes = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
            ?: intArrayOf()
        if (CaptureRequest.CONTROL_AWB_MODE_AUTO in awbModes) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        }
    }

    private fun startDrainLoop() {
        lastEncodedFrameMs = android.os.SystemClock.elapsedRealtime()
        rateStartMs = android.os.SystemClock.elapsedRealtime()
        frameCount = 0
        byteCount = 0
        // Capture ownership before launching: a delayed old worker must never
        // acquire the replacement pipeline's codec after stop/recovery.
        val ownedCodec = encoder ?: return
        val generation = pipelineGeneration
        val frameRateCheck = CameraFrameRateCheck(fps)
        drainThread = thread(name = "PhoneCam-Encoder", isDaemon = true) {
            val info = MediaCodec.BufferInfo()
            var lastEvidenceMs=0L
            var lastRateResult=CameraFrameRateCheck.Result.WAITING
            try {
                while (serviceRunning.get() && encoder === ownedCodec) {
                    val codec = ownedCodec
                    val index = codec.dequeueOutputBuffer(info, 10_000)
                    if(generation!=pipelineGeneration || encoder !== ownedCodec) {
                        if(index>=0) runCatching { codec.releaseOutputBuffer(index,false) }
                        break
                    }
                    when {
                        index >= 0 -> {
                            val buffer = codec.getOutputBuffer(index)
                            if (buffer != null && info.size > 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                buffer.get(bytes)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                    codecConfig = bytes
                                }
                                if (lensPriming && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                    codec.releaseOutputBuffer(index, false)
                                    continue
                                }
                                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) startupEncodedFrames.incrementAndGet()
                                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && firstFramePending.get()) {
                                    val now=android.os.SystemClock.elapsedRealtime()
                                    val rateResult=frameRateCheck.frame(now,info.presentationTimeUs)
                                    if(now-lastEvidenceMs>=500 || rateResult!=lastRateResult) {
                                        lastEvidenceMs=now
                                        lastRateResult=rateResult
                                        CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf(
                                            "measuredEncoderFps" to frameRateCheck.measuredFps.takeIf { fps>=60 },
                                            "encodedRateStatus" to rateResult.name)+startupMeasurements())
                                    }
                                    when (rateResult) {
                                        CameraFrameRateCheck.Result.PASSED -> if (routeIdentityVerified && firstFramePending.compareAndSet(true, false)) {
                                            CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf(
                                                "verifiedEncoderFps" to frameRateCheck.measuredFps.takeIf { fps>=60 },"requestedFps" to fps))
                                            onFirstVideoFrame(ownedCodec,generation)
                                        }
                                        CameraFrameRateCheck.Result.TOO_SLOW -> if (firstFramePending.compareAndSet(true,false)) {
                                            val sensorFps=if(cameraFrameDurationNs>0) 1_000_000_000.0/cameraFrameDurationNs else null
                                            val cameraAtTarget=sensorTimingIsExact && sensorFps!=null && sensorFps>=fps*0.9
                                            if(cameraAtTarget) activeEncoderPlan?.let { CameraEncoder.reject(width,height,fps,bitrate,it) }
                                            CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf(
                                                "rejectedEncoderFps" to frameRateCheck.measuredFps,"requestedFps" to fps))
                                            onConfigurationRejected(generation,
                                                "Requested $fps fps; encoded ${frameRateCheck.measuredFps.toInt()} fps; camera ${sensorFps?.toInt() ?: "unknown"} fps",
                                                rejectCameraMode=!cameraAtTarget)
                                        }
                                        CameraFrameRateCheck.Result.WAITING -> Unit
                                    }
                                }
                                lastEncodedFrameMs = android.os.SystemClock.elapsedRealtime()
                                enqueueFrame(bytes, info.presentationTimeUs, info.flags)
                                frameCount++
                                byteCount += bytes.size
                                updateRate()
                            }
                            codec.releaseOutputBuffer(index, false)
                        }
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outputFormat = codec.outputFormat
                            CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf(
                                "encoderOutputWidth" to runCatching { outputFormat.getInteger(MediaFormat.KEY_WIDTH) }.getOrNull(),
                                "encoderOutputHeight" to runCatching { outputFormat.getInteger(MediaFormat.KEY_HEIGHT) }.getOrNull(),
                                "encoderOutputBitrateBps" to runCatching { outputFormat.getInteger(MediaFormat.KEY_BIT_RATE) }.getOrNull()))
                            val csd0 = outputFormat.getByteBuffer("csd-0")
                            val csd1 = outputFormat.getByteBuffer("csd-1")
                            if (csd0 != null) {
                                val combined = ByteArray(csd0.remaining() + (csd1?.remaining() ?: 0))
                                csd0.get(combined, 0, csd0.remaining())
                                csd1?.get(combined, combined.size - csd1.remaining(), csd1.remaining())
                                codecConfig = combined
                                enqueueFrame(
                                    combined,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_CODEC_CONFIG,
                                )
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                if (serviceRunning.get() && encoder === ownedCodec) {
                    Log.e("PhoneCam-Encoder", "Encoder output failed", error)
                    cameraHandler.post {
                        if (encoder === ownedCodec && generation == pipelineGeneration) {
                            activeEncoderPlan?.let { CameraEncoder.reject(width, height, fps, bitrate, it) }
                            onConfigurationRejected(generation, "Encoder output failed", rejectCameraMode = false)
                        }
                    }
                }
            }
        }
    }

    /** Re-open capture, not the network/service/group, after an encoder failure. */
    private fun recoverEncoder(expected: MediaCodec?, reason: String) {
        cameraHandler.post {
            if (!serviceRunning.get() || shutdownStarted.get() || encoder !== expected) return@post
            if (recovery.pending) return@post
            if (encoderRecoveryAttempts >= 2) {
                setStatus("$reason. Stop and restart the camera if it cannot recover.")
                return@post
            }
            encoderRecoveryAttempts++
            pipelineReady.set(false)
        cameraCatalog.resetRejected()
        recovery.begin()
        highSpeedRecovery.reset()
        reopenGate.reset()
            setStatus("Recovering camera encoder…")
            closePipeline()
            if (serviceRunning.get()) postOpenPipeline()
        }
    }

    private fun prepareViewerEncoder() {
        val current = encoder
        val stale = android.os.SystemClock.elapsedRealtime() - lastEncodedFrameMs > 5_000
        if (current == null || drainThread?.isAlive != true || stale) {
            recoverEncoder(current, "Camera encoder is not producing frames")
        } else requestKeyFrame()
    }

    private fun enqueueFrame(data: ByteArray, timestampUs: Long, flags: Int) {
        val isConfig = (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
        val isKeyFrame = (flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
        val frame = EncodedFrame(data, timestampUs, flags)
        var keyFrameNeeded = false
        videoClients.values.forEach { client ->
            val result = com.adityavarma.phonecam_link.CameraEncodedQueue.offer(
                client.queue, client.awaitingKeyFrame, frame, isConfig, isKeyFrame)
            if (result.requestKeyFrame) keyFrameNeeded = true
        }
        if (keyFrameNeeded) requestKeyFrame()
    }

    private fun startClientSender(client: VideoClient) {
        client.senderThread = thread(
            name = "PhoneCam-Sender-${client.address}",
            isDaemon = true,
        ) {
            while (serviceRunning.get() && videoClients[client.address] === client) {
                val frame = try {
                    client.queue.pollFirst(250, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue
                if (!sendFrameNow(client, frame)) break
            }
        }
    }

    private fun sendFrameNow(client: VideoClient, frame: EncodedFrame): Boolean {
        return try {
            synchronized(client.output) {
                client.output.writeInt(frame.data.size)
                client.output.writeLong(frame.timestampUs)
                client.output.writeInt(frame.flags)
                client.output.write(frame.data)
                client.output.flush()
            }
            true
        } catch (_: Throwable) {
            closeVideoClient(client.address, joinSender = false, expected = client)
            false
        }
    }

    private fun updateRate() {
        val elapsed = android.os.SystemClock.elapsedRealtime() - rateStartMs
        if (elapsed < 1000) return
        synchronized(stateLock) {
            framesState = frameCount
            kbpsState = ((byteCount * 8L) / max(elapsed, 1L)).toInt()
        }
        CameraRuntimeDiagnostics.update(diagnosticExperience,mapOf(
            "requestedBitrateBps" to bitrate,
            "encodedBitrateBps" to (byteCount * 8_000L / max(elapsed, 1L)),
            "encodedBitrateWindowMs" to elapsed))
        byteCount = 0
        rateStartMs = android.os.SystemClock.elapsedRealtime()
    }

    private fun rejoinPcGroupTransport() {
        cameraHandler.post {
            if (!serviceRunning.get() || shutdownStarted.get() ||
                mode != "wifiDirect" || wifiDirectRole != "pcHost") return@post
            closeNetworkTransport()
            listOf(controlThread, videoThread, discoveryThread).forEach { worker ->
                if (worker !== Thread.currentThread()) runCatching { worker?.join(1_000) }
            }
            controlThread = null
            videoThread = null
            discoveryThread = null
            if (!serviceRunning.get()) return@post
            startServers()
            startDiscovery()
            setStatus("Wi-Fi Direct reconnected. Waiting for PC stream connection.")
        }
    }

    private fun restartTransport() {
        closeNetworkTransport()
        startServers()
        if (mode == "wifi" || mode == "wifiDirect") startDiscovery()
        if (mode == "wifiDirect" && wifiDirectRole == "androidHost") {
            wifiDirectController.ensureGroup()
        }
    }

    private fun startDiscovery() {
        if (discoveryThread?.isAlive == true) return
        discoveryThread = thread(name = "PhoneCam-Discovery", isDaemon = true) {
            try {
                discoverySocket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 700
                    bind(InetSocketAddress(DISCOVERY_PORT))
                }
                val buffer = ByteArray(2048)
                while (serviceRunning.get()) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        discoverySocket?.receive(packet) ?: break
                        val request = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        if (request.trim() == DISCOVERY_REQUEST) {
                            sendDiscoveryPresence(packet.address.hostAddress.orEmpty(), packet.port)
                        }
                    } catch (_: SocketTimeoutException) {
                        // A PC-hosted legacy group may drop subnet broadcasts.
                        // Announce directly to the group owner as a reliable path.
                        val direct = WifiDirectController.snapshot()
                        if (direct.role == "pcHost" && direct.peerAddress.isNotBlank()) {
                            sendDiscoveryPresence(direct.peerAddress, DISCOVERY_PORT)
                        }
                    }
                }
            } catch (error: SocketException) {
                if (serviceRunning.get()) {
                    setStatus("Discovery socket: ${error.message}")
                }
            } catch (error: Throwable) {
                if (serviceRunning.get()) setStatus("Discovery: ${error.message}")
            }
        }
    }

    private fun sendDiscoveryPresence(address: String, port: Int) {
        val target = runCatching { java.net.InetAddress.getByName(address) }.getOrNull() ?: return
        val state = JSONObject(snapshot(mode, NetworkAddresses.all()))
        val response = "$DISCOVERY_RESPONSE $state".toByteArray(Charsets.UTF_8)
        runCatching {
            discoverySocket?.send(DatagramPacket(response, response.size, target, port))
        }
    }

    private fun startServers() {
        if (controlServer != null || videoServer != null) return
        controlConnections.open()
        controlThread = thread(name = "PhoneCam-ControlServer", isDaemon = true) {
            try {
                controlServer = ServerSocket(CONTROL_PORT).apply { reuseAddress = true }
                while (serviceRunning.get()) {
                    val socket = controlServer?.accept() ?: break
                    thread(name = "PhoneCam-ControlClient", isDaemon = true) { handleControlClient(socket) }
                }
            } catch (error: SocketException) {
                if (serviceRunning.get()) setStatus("Control socket: ${error.message}")
            } catch (error: Throwable) {
                if (serviceRunning.get()) setStatus("Control server: ${error.message}")
            }
        }

        videoThread = thread(name = "PhoneCam-VideoServer", isDaemon = true) {
            try {
                videoServer = ServerSocket(VIDEO_PORT).apply { reuseAddress = true }
                while (serviceRunning.get()) {
                    val socket = videoServer?.accept() ?: break
                    try {
                        attachVideoClient(socket)
                    } catch (_: IOException) {
                        runCatching { socket.close() }
                    }
                }
            } catch (error: SocketException) {
                if (serviceRunning.get()) setStatus("Video socket: ${error.message}")
            } catch (error: Throwable) {
                if (serviceRunning.get()) setStatus("Video server: ${error.message}")
            }
        }
    }

    private fun attachVideoClient(socket: Socket) = synchronized(clientAttachLock) {
        if (!serviceRunning.get() || !pipelineReady.get()) {
            runCatching { socket.close() }
            return@synchronized
        }
        val address = socket.inetAddress?.hostAddress.orEmpty()
        if (address.isBlank() || address in blockedPeers) {
            runCatching { socket.close() }
            return@synchronized
        }
        closeVideoClient(address)
        socket.tcpNoDelay = true
        socket.keepAlive = true
        val output = DataOutputStream(socket.getOutputStream())
        writeStreamHeader(output)
        codecConfig?.let { config ->
            output.writeInt(config.size)
            output.writeLong(0L)
            output.writeInt(MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
            output.write(config)
        }
        output.flush()
        val client = VideoClient(address, socket, output)
        videoClients[address] = client
        updateConnectedClient(address, null, videoConnected = true)
        startClientSender(client)
        prepareViewerEncoder()
        setState(connected = true, status = "${videoClients.size} PC${if (videoClients.size == 1) "" else "s"} connected")
    }

    private fun writeStreamHeader(output: DataOutputStream) {
        output.writeInt(STREAM_MAGIC)
        output.writeInt(STREAM_VERSION)
        output.writeInt(width)
        output.writeInt(height)
        output.writeInt(fps)
        output.writeInt(orientationDegrees())
        output.writeInt(if (mirror) 1 else 0)
        output.writeInt(bitrate)
        val identity=serviceId.toByteArray(Charsets.UTF_8)
        output.writeInt(identity.size)
        output.write(identity)
    }

    private fun closeVideoClient(address: String, joinSender: Boolean = true, expected: VideoClient? = null) {
        val client = if (expected == null) videoClients.remove(address) ?: return
        else if (videoClients.remove(address, expected)) expected else return
        client.queue.clear()
        runCatching { client.output.close() }
        runCatching { client.socket.close() }
        client.senderThread?.interrupt()
        if (joinSender && client.senderThread !== Thread.currentThread()) {
            runCatching { client.senderThread?.join(1_000) }
        }
        updateConnectedClient(address, null, videoConnected = false)
        synchronized(stateLock) {
            connectedState = videoClients.isNotEmpty()
            statusState = if (videoClients.isEmpty()) "Waiting for PC" else
                "${videoClients.size} PCs connected"
        }
    }

    private fun closeAllVideoClients() = synchronized(clientAttachLock) {
        videoClients.keys.toList().forEach(::closeVideoClient)
    }

    private fun handleControlClient(socket: Socket) {
        val clientAddress = socket.inetAddress?.hostAddress.orEmpty()
        controlConnections.serve(socket, { serviceRunning.get() }) { client ->
            controlClients[clientAddress] = socket
            updateConnectedClient(clientAddress, "Windows PC", controlConnected = true)
            try {
                client.tcpNoDelay = true
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                val writer = client.getOutputStream().bufferedWriter(Charsets.UTF_8)
                writer.write(JSONObject().put("event", "hello").put("protocol", STREAM_VERSION).put("serviceId", serviceId).toString())
                writer.newLine()
                writer.flush()
                while (serviceRunning.get()) {
                    val line = reader.readLine() ?: break
                    val response = runCatching { handleCommand(JSONObject(line), clientAddress) }
                        .getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "Invalid command") }
                    writer.write(response.toString())
                    writer.newLine()
                    writer.flush()
                }
            } finally {
                if (controlClients.remove(clientAddress, socket)) {
                    updateConnectedClient(clientAddress, null, controlConnected = false)
                }
            }
        }
    }

    private fun handleCommand(command: JSONObject, clientAddress: String): JSONObject {
        val name = command.optString("command")
        return when (name) {
            "ping" -> JSONObject().put("ok", true).put("reply", "pong")
            "registerClient" -> {
                blockedPeers.remove(clientAddress)
                updateConnectedClient(
                    clientAddress,
                    command.optString("name", "Windows PC").take(80),
                )
                JSONObject().put("ok", true)
            }
            "getState" -> JSONObject(snapshot(mode, NetworkAddresses.all()))
            "listCameras" -> JSONObject().put("ok", true).put("cameras", cameraInfoJson())
            "setCamera" -> {
                val error = switchCamera(command.getString("cameraId"))
                JSONObject(snapshot(mode, NetworkAddresses.all())).put("ok", error == null).apply {
                    error?.let { put("error", it) }
                }
            }
            "setFocusMode" -> {
                setFocusMode(command.optString("mode", "continuous"))
                JSONObject().put("ok", true)
            }
            "tapFocus" -> {
                tapFocus(command.optDouble("x", 0.5), command.optDouble("y", 0.5))
                JSONObject().put("ok", true)
            }
            "requestKeyFrame" -> {
                requestKeyFrame()
                JSONObject().put("ok", true)
            }
            "setStreamConfig" -> {
                val error = reconfigureStream(
                    command.optInt("width", width),
                    command.optInt("height", height),
                    command.optInt("fps", fps),
                    command.optInt("bitrate", bitrate),
                    command.optString("orientation", orientation),
                    command.optBoolean("mirror", mirror),
                )
                JSONObject(snapshot(mode, NetworkAddresses.all())).put("ok", error == null).apply {
                    error?.let { put("error", it) }
                }
            }
            else -> JSONObject().put("ok", false).put("error", "Unknown command: $name")
        }
    }

    private fun updateConnectedClient(
        address: String,
        name: String?,
        controlConnected: Boolean? = null,
        videoConnected: Boolean? = null,
    ) {
        if (address.isBlank()) return
        synchronized(stateLock) {
            val current = connectedClientsState[address] ?: ConnectedClientState()
            val next = current.copy(
                name = name?.takeIf { it.isNotBlank() } ?: current.name,
                controlConnected = controlConnected ?: current.controlConnected,
                videoConnected = videoConnected ?: current.videoConnected,
            )
            if (!next.controlConnected && !next.videoConnected) {
                connectedClientsState.remove(address)
            } else {
                connectedClientsState[address] = next
            }
        }
    }

    private fun cameraInfoJson(): JSONArray {
        val result = JSONArray()
        cameraCatalog.choices().forEach { result.put(JSONObject(it.asMap())) }
        return result
    }

    /** Serializes local and remote edits with the capture handler. */
    private fun cameraEdit(edit: () -> String?): String? {
        if (Looper.myLooper() == cameraHandler.looper) return edit()
        val task = FutureTask<String?> { edit() }
        cameraHandler.post(task)
        return try { task.get(10, TimeUnit.SECONDS) }
        catch (error: Exception) {
            task.cancel(false)
            "Camera settings are still applying: ${error.message}"
        }
    }

    private fun switchCamera(nextSelectionId: String): String? = cameraEdit {
        if (recovery.pending) return@cameraEdit "Camera settings are still applying"
        // A new requested edit gets fresh encoder plans before preflight validation.
        cameraCatalog.resetRejected()
        val choice = cameraCatalog.resolve(nextSelectionId) ?: return@cameraEdit "Camera is unavailable"
        val supported = cameraCatalog.select(choice, width, height, fps, bitrate = bitrate)
            ?: return@cameraEdit "No supported video modes exposed for ${choice.name}"
        if (CameraEncoder.select(supported.width, supported.height, supported.fps, bitrate) == null) {
            return@cameraEdit "Selected bitrate is unsupported for this lens/video mode"
        }
        if (choice.id == selectionId && supported == captureMode && pipelineReady.get()) return@cameraEdit null
        pipelineReady.set(false)
        cameraCatalog.resetRejected()
        recovery.begin()
        highSpeedRecovery.reset()
        reopenGate.reset()
        recoveryMessage = null
        closeAllVideoClients()
        closePipeline()
        val previousWidth = width
        val previousHeight = height
        val previousFps = fps
        applyChoice(choice)
        applyMode(supported)
        if (width != previousWidth || height != previousHeight || fps != previousFps)
            recoveryMessage = "Adjusted to ${profileLabel()}; selected lens takes priority, resolution before FPS"
        setState(camera = selectionId, status = "Applying ${choice.name}: ${profileLabel()}")
        postOpenPipeline()
        null
    }

    private fun reconfigureStream(
        requestedWidth: Int,
        requestedHeight: Int,
        requestedFps: Int,
        requestedBitrate: Int,
        requestedOrientation: String,
        requestedMirror: Boolean,
    ): String? = cameraEdit {
        if (recovery.pending) return@cameraEdit "Camera settings are still applying"
        // A new requested edit gets fresh encoder plans before preflight validation.
        cameraCatalog.resetRejected()
        val choice = cameraCatalog.resolve(selectionId) ?: return@cameraEdit "Camera is unavailable"
        val nextBitrate = requestedBitrate.coerceIn(500_000, 100_000_000)
        // A bitrate-only edit must not silently resize or change FPS to hide an unsupported target.
        if (nextBitrate != bitrate && requestedWidth == width && requestedHeight == height &&
            requestedFps == fps && CameraEncoder.select(width, height, fps, nextBitrate) == null) {
            return@cameraEdit "H.264 encoder does not support that bitrate for the current video mode"
        }
        val supported = cameraCatalog.select(choice, requestedWidth, requestedHeight, requestedFps,
            bitrate = nextBitrate)
            ?: return@cameraEdit "No supported video modes exposed for ${choice.name} at that bitrate"
        if (CameraEncoder.select(supported.width, supported.height, supported.fps, nextBitrate) == null) {
            return@cameraEdit "H.264 encoder does not support that video mode at ${nextBitrate / 1_000_000.0} Mbps"
        }
        val nextOrientation = normalizeOrientation(requestedOrientation)
        val pipelineChanged = supported != captureMode || nextBitrate != bitrate || !pipelineReady.get()
        val displayChanged = nextOrientation != orientation || requestedMirror != mirror
        if (!pipelineChanged && !displayChanged) return@cameraEdit null
        pipelineReady.set(false)
        cameraCatalog.resetRejected()
        recovery.begin()
        highSpeedRecovery.reset()
        reopenGate.reset()
        recoveryMessage = null
        closeAllVideoClients()
        if (pipelineChanged) closePipeline()
        applyMode(supported)
        if (width != requestedWidth || height != requestedHeight || fps != requestedFps)
            recoveryMessage = "Adjusted to ${profileLabel()}; lens and resolution take priority over FPS"
        bitrate = nextBitrate
        orientation = nextOrientation
        mirror = requestedMirror
        setStatus("Applying ${profileLabel()}")
        if (pipelineChanged) {
            postOpenPipeline()
        } else {
            configuration()?.let { recovery.succeeded(it); cameraCatalog.verify(it.choice,it.mode) }
            reopenGate.reset()
            settingsNotice = recoveryMessage.orEmpty()
            CameraRuntimeDiagnostics.record(diagnosticExperience,"ready",mapOf("mode" to captureMode?.asMap(),"notice" to settingsNotice)+CameraRuntimeDiagnostics.measurements(diagnosticExperience))
            pipelineReady.set(true)
            setStatus("Camera ready")
            requestKeyFrame()
        }
        null
    }

    private fun postOpenPipeline() {
        val generation = pipelineGeneration
        val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
        fun openWhenClosed() {
            if (!serviceRunning.get() || shutdownStarted.get() || generation != pipelineGeneration) return
            val delay=reopenGate.delayMs(android.os.SystemClock.elapsedRealtime())
            if(delay>0) {
                cameraHandler.postDelayed({ openWhenClosed() },delay)
                return
            }
            if ((closingCameras.isNotEmpty() || pendingCodecReleases.get() > 0) && android.os.SystemClock.elapsedRealtime() < deadline) {
                cameraHandler.postDelayed({ openWhenClosed() }, 50)
            } else if (closingCameras.isNotEmpty() || pendingCodecReleases.get() > 0) {
                onCameraUnavailable(generation,"Previous camera is still closing")
            } else openPipeline()
        }
        cameraHandler.post { openWhenClosed() }
    }

    private fun applyMode(supported: CameraMode) {
        captureMode = supported
        supported.routeCameraId?.let { cameraId = it; physicalCameraId = supported.routePhysicalId }
        width = supported.width
        height = supported.height
        fps = supported.fps
    }

    private fun applyChoice(choice: LensChoice) {
        activeChoice = choice
        physicalCameraId = choice.physicalCameraId
        selectionId = choice.id
        cameraId = choice.cameraId
        zoomRatio = choice.zoomRatio
    }

    private fun applyZoom(builder: CaptureRequest.Builder) {
        if (physicalCameraId != null) return
        CameraZoomControl.apply(cameraManager.getCameraCharacteristics(cameraId), physicalCameraId,
            captureMode, zoomRatio, builder)
    }

    private fun setFocusMode(mode: String) {
        focusMode = when (mode) {
            "locked", "off" -> mode
            else -> "continuous"
        }
        cameraHandler.post {
            val builder = captureBuilder ?: return@post
            runCatching {
                applyFocusMode(builder)
                applyRepeatingRequest()
            }.onFailure { setStatus("Focus change rejected: ${it.message}") }
        }
    }

    private fun applyFocusMode(builder: CaptureRequest.Builder) {
        val available = cameraManager.getCameraCharacteristics(physicalCameraId ?: cameraId)
            .get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            ?: intArrayOf()
        val desired = when {
            focusMode == "off" -> CaptureRequest.CONTROL_AF_MODE_OFF
            focusMode == "continuous" &&
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in available ->
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            CaptureRequest.CONTROL_AF_MODE_AUTO in available -> CaptureRequest.CONTROL_AF_MODE_AUTO
            else -> CaptureRequest.CONTROL_AF_MODE_OFF
        }
        builder.set(CaptureRequest.CONTROL_AF_MODE, desired)
        builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
    }

    private fun tapFocus(normalizedX: Double, normalizedY: Double) {
        cameraHandler.post {
            runCatching {
            val builder = captureBuilder ?: return@post
            val session = captureSession ?: return@post
            val characteristics = cameraManager.getCameraCharacteristics(physicalCameraId ?: cameraId)
            val sensor = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
            val maxAf = characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
            if (maxAf <= 0) return@post
            val x = (sensor.left + normalizedX.coerceIn(0.0, 1.0) * sensor.width()).roundToInt()
            val y = (sensor.top + normalizedY.coerceIn(0.0, 1.0) * sensor.height()).roundToInt()
            val halfWidth = max(sensor.width() / 12, 32)
            val halfHeight = max(sensor.height() / 12, 32)
            val region = Rect(
                (x - halfWidth).coerceIn(sensor.left, sensor.right - 2),
                (y - halfHeight).coerceIn(sensor.top, sensor.bottom - 2),
                (x + halfWidth).coerceIn(sensor.left + 2, sensor.right),
                (y + halfHeight).coerceIn(sensor.top + 2, sensor.bottom),
            )
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(MeteringRectangle(region, 1000)))
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            runCatching {
                if (session is CameraConstrainedHighSpeedCaptureSession) {
                    session.setRepeatingBurst(
                        session.createHighSpeedRequestList(builder.build()),
                        null,
                        cameraHandler,
                    )
                } else {
                    session.capture(builder.build(), null, cameraHandler)
                }
            }
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            runCatching { applyRepeatingRequest() }
            }.onFailure { setStatus("Focus request rejected: ${it.message}") }
        }
    }

    private fun requestKeyFrame() {
        if (Build.VERSION.SDK_INT < 19) return
        cameraHandler.post {
            runCatching {
                encoder?.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                })
            }
        }
    }

    private fun closePipeline() = synchronized(pipelineLock) {
        pipelineReady.set(false)
        pipelineGeneration++
        lensPriming = false
        lensPrimed = false
        // Stop producing input before touching MediaCodec.  Disconnect, a
        // Camera2 callback, and the UI can all request shutdown at nearly the
        // same time, so detach every shared reference first and release each
        // object exactly once.
        val sessionToClose = captureSession.also { captureSession = null }
        captureBuilder = null
        val cameraToClose = cameraDevice.also { cameraDevice = null }
        val codecToClose = encoder.also { encoder = null }
        val surfaceToClose = encoderSurface.also { encoderSurface = null }
        val drainToJoin = drainThread.also { drainThread = null }

        sessionToClose?.runCatching { stopRepeating() }
        sessionToClose?.runCatching { abortCaptures() }
        sessionToClose?.runCatching { close() }
        val cameraClosed = cameraToClose?.let { camera ->
            CountDownLatch(1).also { closingCameras[camera] = it }
        }
        cameraToClose?.runCatching { close() }?.onFailure {
            closingCameras.remove(cameraToClose)?.countDown()
        }

        // dequeueOutputBuffer returns within 10 ms.  Wake and join the drain
        // worker before stop/release so it can never call a released codec.
        drainToJoin?.interrupt()
        if (drainToJoin != null && drainToJoin !== Thread.currentThread()) {
            runCatching { drainToJoin.join(3_000) }
        }
        if (drainToJoin?.isAlive == true || (cameraClosed?.count ?: 0L) > 0L) {
            // Some OEM codecs can remain inside dequeueOutputBuffer longer
            // than their requested timeout. Releasing that codec underneath
            // the drain thread crashes the process in native MediaCodec code.
            // Transfer final ownership to a deferred cleanup worker instead.
            pendingCodecReleases.incrementAndGet()
            thread(name = "PhoneCam-DeferredEncoderClose", isDaemon = true) {
                try {
                runCatching { drainToJoin?.join() }
                runCatching { cameraClosed?.await(5, TimeUnit.SECONDS) }
                codecToClose?.runCatching { stop() }
                codecToClose?.runCatching { release() }
                surfaceToClose?.runCatching { release() }
                } finally { pendingCodecReleases.decrementAndGet() }
            }
        } else {
            codecToClose?.runCatching { stop() }
            codecToClose?.runCatching { release() }
            surfaceToClose?.runCatching { release() }
        }

        videoClients.values.forEach {
            it.queue.clear()
            it.awaitingKeyFrame.set(true)
        }
        codecConfig = null
    }

    private fun closeNetworkTransport() {
        closeAllVideoClients()
        controlConnections.closeAll()
        controlClients.clear()
        blockedPeers.clear()
        runCatching { discoverySocket?.close() }
        runCatching { controlServer?.close() }
        runCatching { videoServer?.close() }
        discoverySocket = null
        controlServer = null
        videoServer = null
    }

    private fun closeTransports() {
        closeNetworkTransport()
    }

    private fun shutdownResources() {
        closeTransports()
        if (::cameraThread.isInitialized && cameraThread.isAlive &&
            Looper.myLooper() != cameraThread.looper
        ) {
            val pipelineClosed = CountDownLatch(1)
            val posted = cameraHandler.post {
                try {
                    closePipeline()
                } catch (error: Exception) {
                    Log.e("PhoneCam-Experimental", "Camera pipeline close failed", error)
                } finally {
                    pipelineClosed.countDown()
                }
            }
            if (posted) {
                runCatching { pipelineClosed.await(6, TimeUnit.SECONDS) }
            } else {
                closePipeline()
            }
        } else {
            closePipeline()
        }
        if (::cameraThread.isInitialized) {
            cameraThread.quitSafely()
            if (Thread.currentThread() !== cameraThread) {
                runCatching { cameraThread.join(2_000) }
            }
        }
    }

    private fun stopSelfSafely() {
        if (!shutdownStarted.compareAndSet(false, true)) return
        serviceRunning.set(false)
        setState(running = false, connected = false, status = "Stopping camera…")
        thread(name = "PhoneCam-Shutdown", isDaemon = true) {
            try {
                shutdownResources()
            } catch (error: Exception) {
                Log.e("PhoneCam-Experimental", "Service cleanup failed", error)
            } finally {
                Handler(Looper.getMainLooper()).post {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun normalizeOrientation(value: String?): String = when (value) {
        "portraitRight", "landscapeFlipped", "portraitLeft" -> value
        else -> "landscape"
    }

    private fun orientationDegrees(): Int = when (orientation) {
        "portraitRight" -> 90
        "landscapeFlipped" -> 180
        "portraitLeft" -> 270
        else -> 0
    }

    private fun profileLabel(): String = "$width×$height at $fps fps"

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL,
                "PhoneCam streaming",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps the phone camera available to the PC"
                setShowBadge(false)
            },
        )
    }

    private fun notification(text: String) = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("PhoneCam Link is active")
        .setContentText(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .addAction(
            0,
            "Stop",
            PendingIntent.getService(
                this,
                1,
                Intent(this, CameraStreamingService::class.java).apply { action = ACTION_STOP },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun setStatus(status: String) {
        setState(status = status)
        updateNotification(status)
    }

    private fun setState(
        running: Boolean? = null,
        connected: Boolean? = null,
        camera: String? = null,
        status: String? = null,
    ) {
        synchronized(stateLock) {
            running?.let { runningState = it }
            connected?.let { connectedState = it }
            camera?.let { cameraState = it }
            cameraDeviceState = cameraId
            physicalCameraState = physicalCameraId.orEmpty()
            status?.let { statusState = it }
            widthState = width
            heightState = height
            fpsState = fps
            bitrateState = bitrate
            orientationState = orientation
            mirrorState = mirror
            modeState = mode
            configuringState = recovery.pending
            settingsNoticeState = settingsNotice
        }
    }

    companion object {
        const val ACTION_START = "com.adityavarma.phonecam.START"
        const val ACTION_STOP = "com.adityavarma.phonecam.STOP"
        const val ACTION_DISCONNECT_PEER = "com.adityavarma.phonecam.DISCONNECT_PEER"
        const val ACTION_SET_CAMERA = "com.adityavarma.phonecam.SET_CAMERA"
        const val ACTION_SET_FOCUS = "com.adityavarma.phonecam.SET_FOCUS"
        const val ACTION_TAP_FOCUS = "com.adityavarma.phonecam.TAP_FOCUS"
        const val ACTION_SET_STREAM_CONFIG = "com.adityavarma.phonecam.SET_STREAM_CONFIG"
        const val CONTROL_PORT = 27183
        const val VIDEO_PORT = 27184
        const val DISCOVERY_PORT = 27182
        const val STREAM_MAGIC = 0x50434C31
        const val STREAM_VERSION = 3
        private const val DISCOVERY_REQUEST = "PCL_DISCOVER_V2"
        private const val DISCOVERY_RESPONSE = "PCL2"
        private const val NOTIFICATION_ID = 27183
        private const val NOTIFICATION_CHANNEL = "phonecam_streaming"

        @Volatile private var instance: CameraStreamingService? = null
        private val stateLock = Any()
        private var runningState = false
        private var connectedState = false
        private var statusState = "Ready"
        private var cameraState = ""
        private var cameraDeviceState = ""
        private var physicalCameraState = ""
        private var framesState = 0L
        private var kbpsState = 0
        private var widthState = 1920
        private var heightState = 1080
        private var fpsState = 30
        private var bitrateState = 6_000_000
        private var orientationState = "landscape"
        private var mirrorState = false
        private var modeState = "wifi"
        private var configuringState = false
        private var settingsNoticeState = ""
        private data class ConnectedClientState(
            val name: String = "Windows PC",
            val controlConnected: Boolean = false,
            val videoConnected: Boolean = false,
        )
        private val connectedClientsState = linkedMapOf<String, ConnectedClientState>()

        fun snapshot(mode: String, addresses: Map<String, String>): Map<String, Any> =
            synchronized(stateLock) {
            val direct = WifiDirectController.snapshot()
            mapOf(
                "running" to runningState,
                "serviceId" to (instance?.serviceId.orEmpty()),
                "settingsApplying" to configuringState,
                "settingsNotice" to settingsNoticeState,
                "connected" to connectedState,
                "status" to statusState,
                "cameraId" to cameraState,
                "cameraDeviceId" to cameraDeviceState,
                "physicalCameraId" to physicalCameraState,
                "address" to if (mode == "wifiDirect") {
                    NetworkAddresses.forInterface(direct.interfaceName)
                        ?: addresses["wifiDirect"]
                        ?: addresses["wifi"]
                        ?: "Not assigned yet"
                } else {
                    addresses[mode] ?: addresses["wifi"] ?: "127.0.0.1"
                },
                "addresses" to addresses,
                "frames" to framesState,
                "kbps" to kbpsState,
                "width" to widthState,
                "height" to heightState,
                "fps" to fpsState,
                "bitrate" to bitrateState,
                "orientation" to orientationState,
                "mirror" to mirrorState,
                "mode" to modeState,
                "wifiDirectActive" to direct.active,
                "wifiDirectSsid" to direct.ssid,
                "wifiDirectPassphrase" to direct.passphrase,
                "wifiDirectStatus" to direct.status,
                "wifiDirectRole" to direct.role,
                "controlPort" to CONTROL_PORT,
                "videoPort" to VIDEO_PORT,
                "discoveryPort" to DISCOVERY_PORT,
                "protocol" to STREAM_VERSION,
                "deviceName" to listOf(Build.MANUFACTURER, Build.MODEL)
                    .filter { it.isNotBlank() }
                    .joinToString(" "),
                "connectedDevices" to connectedClientsState.map { (address, client) ->
                    mapOf(
                        "name" to client.name,
                        "address" to address,
                        "connected" to (client.controlConnected || client.videoConnected),
                    )
                },
            )
        }

        fun onPcGroupAvailable() {
            instance?.rejoinPcGroupTransport()
        }

        fun requestStop(): Boolean {
            val service = instance ?: run {
                synchronized(stateLock) {
                    runningState = false
                    configuringState = false
                    connectedState = false
                    statusState = "Ready"
                }
                return false
            }
            service.stopSelfSafely()
            return true
        }

        fun applyCameraCommand(command: String, arguments: Map<String, Any?>): Map<String, Any> {
            val service = instance ?: return mapOf("ok" to false, "error" to "Camera is not running")
            val error = when (command) {
                "setCamera" -> service.switchCamera(arguments["cameraId"]?.toString().orEmpty())
                "setStreamConfig" -> service.reconfigureStream(
                    (arguments["width"] as? Number)?.toInt() ?: service.width,
                    (arguments["height"] as? Number)?.toInt() ?: service.height,
                    (arguments["fps"] as? Number)?.toInt() ?: service.fps,
                    (arguments["bitrate"] as? Number)?.toInt() ?: service.bitrate,
                    arguments["orientation"]?.toString() ?: service.orientation,
                    arguments["mirror"] as? Boolean ?: service.mirror)
                else -> "Unknown camera settings command: $command"
            }
            return CameraCommandReply.create(snapshot(service.mode, NetworkAddresses.all()), error)
        }

        fun hasCameraWork(): Boolean = instance != null

        fun isStopping(): Boolean = instance?.shutdownStarted?.get() == true

        fun isRunning(): Boolean = synchronized(stateLock) { runningState }

        fun streamingPeerAddresses(): Set<String> = synchronized(stateLock) {
            connectedClientsState
                .filterValues { it.videoConnected }
                .keys
                .toSet()
        }

        fun disconnectPeer(address: String): Boolean {
            val service = instance ?: return false
            service.blockedPeers.add(address)
            runCatching { service.controlClients.remove(address)?.close() }
            service.closeVideoClient(address)
            return true
        }
    }
}
