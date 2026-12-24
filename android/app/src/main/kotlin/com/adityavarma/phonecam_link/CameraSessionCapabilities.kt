package com.adityavarma.phonecam_link
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaCodec
import android.os.Build
import android.util.Range
import android.util.Size

/** Query requested recording parameters instead of assuming the default session is exhaustive. */
object CameraSessionCapabilities {
    private val queryNotes=java.util.concurrent.ConcurrentHashMap<String,String>()
    fun diagnostics(): Map<String,String> = queryNotes.toMap()
    fun output(manager: CameraManager,cameraId: String,output: OutputConfiguration) {
        if (Build.VERSION.SDK_INT>=33) {
            val uses=manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES) ?: longArrayOf()
            val record=CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES_VIDEO_RECORD.toLong()
            if (record in uses) output.streamUseCase=record
        }
    }
    fun parameters(info: CameraCharacteristics,builder: CaptureRequest.Builder,mode: CameraMode,config: SessionConfiguration) {
        if (Build.VERSION.SDK_INT>=28 && CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE in info.availableSessionKeys.orEmpty()) {
            builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,Range(mode.minFps,mode.fps))
            config.sessionParameters=builder.build()
        }
    }
    fun modes(manager: CameraManager,cameraId: String,physicalId: String?,size: Size,
              defaultRanges: List<Range<Int>>): List<CameraMode> {
        val key="$cameraId/${physicalId.orEmpty()}/$size"
        if (Build.VERSION.SDK_INT<35) { queryNotes[key]="API <35: static metadata/profile discovery";return emptyList() }
        return runCatching {
            if (!manager.isCameraDeviceSetupSupported(cameraId)) {
                queryNotes[key]="HAL has no CameraDeviceSetup";return@runCatching emptyList()
            }
            val setup=manager.getCameraDeviceSetup(cameraId)
            val info=manager.getCameraCharacteristics(cameraId)
            val canQueryRate=CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE in info.availableSessionKeys.orEmpty()
            val updatedRate=CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES in info.availableSessionCharacteristicsKeys.orEmpty()
            if (!canQueryRate && !updatedRate) {
                queryNotes[key]="HAL has no frame-rate-aware session query";return@runCatching emptyList()
            }
            val output=OutputConfiguration(size,MediaCodec::class.java).apply {
                physicalId?.let { setPhysicalCameraId(it) };output(manager,cameraId,this)
            }
            val callback=object: CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession)=Unit
                override fun onConfigureFailed(session: CameraCaptureSession)=Unit
            }
            fun config(mode: CameraMode?): SessionConfiguration {
                val result=SessionConfiguration(SessionConfiguration.SESSION_REGULAR,listOf(output),
                    java.util.concurrent.Executor { it.run() },callback)
                if (mode!=null) parameters(info,setup.createCaptureRequest(CameraDevice.TEMPLATE_RECORD),mode,result)
                return result
            }
            val initial=runCatching { setup.getSessionCharacteristics(config(null)) }.getOrNull()
            val initialRanges=initial?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()
            val candidates=CameraSessionQueryPolicy.candidates((defaultRanges+initialRanges).map {
                CameraModeDiscovery.FpsRange(it.lower,it.upper) },canQueryRate)
            val modes=mutableListOf<CameraMode>();val notes=mutableListOf<String>()
            val visited=mutableSetOf<CameraModeDiscovery.FpsRange>()
            fun check(range: CameraModeDiscovery.FpsRange): List<CameraModeDiscovery.FpsRange> {
                if (!visited.add(range)) return emptyList()
                return runCatching {
                    val mode=CameraMode(size.width,size.height,range.upper,false,range.lower,
                        evidence="parameterized recording session query")
                    val configuration=config(if (canQueryRate) mode else null)
                    val sessionInfo=setup.getSessionCharacteristics(configuration)
                    val exposed=sessionInfo.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                        ?.toList().orEmpty().map { CameraModeDiscovery.FpsRange(it.lower,it.upper) }
                    val supported=range in exposed && setup.isSessionConfigurationSupported(configuration)
                    if (supported) {
                        val duration=runCatching { sessionInfo.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                            ?.getOutputMinFrameDuration(MediaCodec::class.java,size) ?: 0L }.getOrDefault(0L)
                        if (canQueryRate || CameraModeDiscovery.modes(size.width,size.height,duration,
                                listOf(range),emptyList()).isNotEmpty()) modes+=mode
                    }
                    notes+="${range.lower}-${range.upper}: ${if(supported) "accepted" else "not exposed/supported"}"
                    exposed.filter { it.upper==range.upper }
                }.getOrElse { notes+="${range.lower}-${range.upper}: ${it.javaClass.simpleName}: ${it.message}";emptyList() }
            }
            candidates.forEach { range -> check(range).forEach { check(it) } }
            queryNotes[key]=notes.joinToString("; ");modes.distinctBy { it.variant }
        }.getOrElse { queryNotes[key]="Query failed: ${it.javaClass.simpleName}: ${it.message}";emptyList() }
    }
    /** Optional query through an already opened device; no additional camera/encoder is opened. */
    fun openedModes(camera: CameraDevice,manager: CameraManager,current: CameraMode,
        surface: android.view.Surface): List<CameraMode> {
        val key="opened/${camera.id}/${current.routePhysicalId.orEmpty()}/${current.width}x${current.height}"
        if(current.highSpeed) return emptyList()
        // CameraDevice's legacy query ignores session parameters when Setup is unsupported.
        if(Build.VERSION.SDK_INT<35 || !manager.isCameraDeviceSetupSupported(camera.id)) {
            queryNotes[key]="Opened-device query ignores FPS parameters without CameraDeviceSetup; no higher FPS inferred"
            return emptyList()
        }
        val info=manager.getCameraCharacteristics(camera.id)
        if(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE !in info.availableSessionKeys.orEmpty()) {
            queryNotes[key]="FPS is not a session parameter; no rate inferred from geometry-only support"
            return emptyList()
        }
        val ranges=CameraSessionQueryPolicy.openedCandidates(
            info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map {
                CameraModeDiscovery.FpsRange(it.lower,it.upper) },true,true,current)
        val notes=mutableListOf<String>()
        val modes=ranges.mapNotNull { range -> runCatching {
            val mode=current.copy(fps=range.upper,minFps=range.lower,highSpeed=false,
                evidence="opened device session query with FPS parameter; output verification required")
            val output=OutputConfiguration(surface).apply {
                current.routePhysicalId?.let { setPhysicalCameraId(it) }
                outputForInfo(info,this)
            }
            val config=SessionConfiguration(SessionConfiguration.SESSION_REGULAR,listOf(output),
                java.util.concurrent.Executor { it.run() },object: CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession)=Unit
                    override fun onConfigureFailed(session: CameraCaptureSession)=Unit
                })
            parameters(info,camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD),mode,config)
            val setup=manager.getCameraDeviceSetup(camera.id)
            val exposed=setup.getSessionCharacteristics(config).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
            val supported=Range(range.lower,range.upper) in exposed && camera.isSessionConfigurationSupported(config)
            notes+="${range.lower}-${range.upper}: $supported (rate-specific characteristics + actual encoder Surface)"
            mode.takeIf { supported }
        }.getOrElse { notes+="${range.lower}-${range.upper}: ${it.javaClass.simpleName}: ${it.message}";null } }
        queryNotes[key]=notes.joinToString("; ")
        return modes
    }
    private fun outputForInfo(info: CameraCharacteristics,output: OutputConfiguration) {
        if(Build.VERSION.SDK_INT>=33) {
            val record=CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES_VIDEO_RECORD.toLong()
            if(record in (info.get(CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES) ?: longArrayOf())) output.streamUseCase=record
        }
    }

}
