package com.adityavarma.phonecam_link

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodec
import android.os.Build
import android.util.Size
import kotlin.math.abs

/** A user-facing lens choice. One Camera2 device may provide several choices. */
data class LensChoice(
    val id: String,
    val cameraId: String,
    val zoomRatio: Float,
    val name: String,
    val facing: String,
    val focalLengthMm: Float?,
    val focalLengthsMm: List<Float>,
    val opticalScale: Float,
    val physicalCameraId: String?,
    val manualFocus: Boolean,
    val logicalMultiCamera: Boolean,
    val modes: List<CameraMode>,
    val discoveredModes: List<CameraMode>,
    val advertisedCapabilities: List<CameraAdvertisedCapability> = emptyList(),
    val hardwareSignature: String = "",
) {
    fun asMap(): Map<String, Any> = buildMap {
        put("id", id)
        put("cameraId", cameraId)
        put("zoomRatio", zoomRatio.toDouble())
        put("name", name)
        put("facing", facing)
        put("opticalScale", opticalScale.toDouble())
        put("manualFocus", manualFocus)
        put("focalLengthsMm", focalLengthsMm.map { it.toDouble() })
        put("sensorCameraId", physicalCameraId ?: cameraId)
        put("selectionType", if (physicalCameraId != null) "physicalOutput" else "direct")
        put("logicalMultiCamera", logicalMultiCamera)
        val profiles = modes.map { it.token }.distinct()
        put("modes", modes.map { it.asMap() })
        put("discoveredModes", discoveredModes.map { it.asMap() })
        put("advertisedModes", advertisedCapabilities.map { candidate -> candidate.asMap(discoveredModes.any {
            it.width == candidate.width && it.height == candidate.height && it.fps == candidate.maxFps && it.minFps == candidate.minFps
        }) })
        put("automatic", false)
        put("profiles", profiles)
        put("profilesCsv", profiles.joinToString(","))
        focalLengthMm?.let { put("focalLengthMm", it.toDouble()) }
        physicalCameraId?.let { put("physicalCameraId", it) }
    }
}

/** Discovers openable devices and explicitly routed physical outputs. */
class CameraCatalog(private val manager: CameraManager) {
    private data class StreamProfile(val width: Int, val height: Int, val fps: Int)
    private val modeCache = mutableMapOf<String, List<CameraMode>>()
    private val encoderCache = mutableMapOf<StreamProfile, Boolean>()
    private val vendorCache = mutableMapOf<String, List<CameraAdvertisedCapability>>()
    @Volatile private var deviceSignature = ""
    @Volatile private var choiceCache: List<LensChoice>? = null

    fun choices(): List<LensChoice> {
        val signature = manager.cameraIdList.sorted().joinToString("|") + "|permission=${permissionEpoch.get()}"
        if (signature != deviceSignature) synchronized(this) {
            if (signature != deviceSignature) {
                choiceCache = null
                synchronized(modeCache) { modeCache.clear() }
                synchronized(vendorCache) { vendorCache.clear() }
                // Enumeration can shrink temporarily after a HAL error. Only a new edit or
                // service session resets attempted variants; a camera reset must not retry them.
                deviceSignature = signature
            }
        }
        val discovered = choiceCache ?: synchronized(this) {
            choiceCache ?: discover().also {
                CameraCompatibilityStore.catalog(it, it.flatMap { choice -> choice.advertisedCapabilities })
                choiceCache = it
            }
        }
        // Keep raw discovery intact; expose runtime failures and opened-session additions consistently.
        return discovered.map { choice ->
            val all=(choice.modes+openedModes[choice.id].orEmpty()).distinctBy { it.variant }
            choice.copy(modes=availability.available(choice.id,all))
        }
    }

    /** Read once for a capture attempt; every physical member must remain represented. */
    fun physicalOptics(cameraId: String): Map<String,CameraOpticalIdentity.Lens?> {
        if(Build.VERSION.SDK_INT<28) return emptyMap()
        return manager.getCameraCharacteristics(cameraId).physicalCameraIds.associateWith { id ->
            runCatching {
                val info=manager.getCameraCharacteristics(id)
                CameraOpticalIdentity.Lens(
                    info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty(),
                    info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList().orEmpty())
            }.getOrNull()
        }
    }

    fun resetRejected() { rejectedModes.clear(); CameraEncoder.resetRejected() }
    fun beginCaptureSession() { availability.resetFailures(); resetRejected() }
    fun verify(choice: LensChoice,mode: CameraMode) { availability.verify(choice.id,mode) }
    fun registerOpenedModes(choice: LensChoice,modes: List<CameraMode>) {
        if(modes.isEmpty()) return
        openedModes.compute(choice.id) { _,old -> (old.orEmpty()+modes).distinctBy { it.variant } }
    }

    fun wasRejected(choice: LensChoice, mode: CameraMode): Boolean =
        mode.variant in rejectedModes[choice.id].orEmpty()

    fun diagnostics(): String {
        val inventory = CameraCapabilityInventory.snapshot(manager)
        val enumeration = runCatching { manager.cameraIdList.toList() }
        val openable = enumeration.getOrDefault(emptyList())
        val physical = if (Build.VERSION.SDK_INT >= 28) openable.flatMap {
            runCatching { manager.getCameraCharacteristics(it).physicalCameraIds.toList() }.getOrDefault(emptyList())
        } else emptyList()
        val cameras = (openable + physical).distinct().map { id -> runCatching {
            val info = manager.getCameraCharacteristics(id)
            val map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            mapOf("id" to id, "openable" to (id in openable),
                "focalLengthsMm" to info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList(),
                "apertures" to info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList(),
                "physicalIds" to if(Build.VERSION.SDK_INT>=28) info.physicalCameraIds.toList() else emptyList<String>(),
                "zoomRatioRange" to if(Build.VERSION.SDK_INT>=30)
                    info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.toString() else null,
                "zoomRatioRequestSupported" to (Build.VERSION.SDK_INT>=30 &&
                    android.hardware.camera2.CaptureRequest.CONTROL_ZOOM_RATIO in info.availableCaptureRequestKeys),
                "capabilities" to info.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList(),
                "sensorPhysicalSize" to info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.toString(),
                "pixelArraySize" to info.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.toString(),
                "sessionKeys" to if(Build.VERSION.SDK_INT>=28) info.availableSessionKeys?.map { it.name } else null,
                "resultKeys" to info.availableCaptureResultKeys.map { it.name },
                "aeRanges" to info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.map { it.toString() },
                "sizes" to map?.getOutputSizes(MediaCodec::class.java)?.map { size ->
                    mapOf("size" to size.toString(), "minFrameDurationNs" to runCatching {
                        map.getOutputMinFrameDuration(MediaCodec::class.java, size)
                    }.getOrDefault(0L)) },
                "highSpeed" to runCatching { map?.highSpeedVideoSizes?.map { size ->
                    mapOf("size" to size.toString(), "ranges" to map.getHighSpeedVideoFpsRangesFor(size).map { it.toString() })
                } }.getOrNull(),
                "recordingProfiles" to CameraRecordingCapabilities.profiles(id).map { it.toString() })
        }.getOrElse { mapOf("id" to id, "error" to it.toString()) } }
        val choicesResult = runCatching { choices() }
        val diagnosticChoices = choicesResult.getOrDefault(emptyList())
        return org.json.JSONObject(mapOf("device" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "api" to Build.VERSION.SDK_INT, "priority" to "lens > resolution > fps",
            "cameras" to cameras, "choices" to diagnosticChoices.map { it.asMap() },
            "cameraEnumerationError" to enumeration.exceptionOrNull()?.let {
                CameraDiagnosticErrors.details(it, "getCameraIdList") },
            "choiceDiscoveryError" to choicesResult.exceptionOrNull()?.let {
                CameraDiagnosticErrors.details(it, "choices") },
            "runtime" to CameraRuntimeDiagnostics.snapshot(),
            "verifiedModeVariants" to diagnosticChoices.associate { it.id to availability.verified(it.id) },
            "h264Encoders" to CameraEncoder.diagnostics(), "sessionQueries" to CameraSessionCapabilities.diagnostics(),
            "capabilityInventory" to inventory,
            "cameraCompatibility" to CameraCompatibilityStore.snapshot())).toString(2)
    }

    fun invalidate() = synchronized(this) {
        choiceCache = null
        synchronized(modeCache) { modeCache.clear() }
        synchronized(vendorCache) { vendorCache.clear() }
    }

    fun reject(choice: LensChoice, mode: CameraMode) {
        availability.reject(choice.id,mode)
        rejectedModes.computeIfAbsent(choice.id) { java.util.concurrent.ConcurrentHashMap.newKeySet() }
            .add(mode.variant)
    }

    fun restore(choice: LensChoice, mode: CameraMode) {
        availability.restore(choice.id,mode)
        rejectedModes[choice.id]?.remove(mode.variant)
    }

    private fun discover(): List<LensChoice> {
        val devices = manager.cameraIdList.mapNotNull { id ->
            runCatching { id to manager.getCameraCharacteristics(id) }.getOrNull()
        }.toMap()
        val result = mutableListOf<LensChoice>()
        devices.entries.groupBy { facingName(it.value.get(CameraCharacteristics.LENS_FACING)) }
            .forEach { (facing, group) ->
                val anchor = group.firstOrNull { logical(it.value) } ?: group.first()
                val basePower = opticalPower(anchor.value, focal(anchor.value))
                // Only exact IDs establish identity. Similar focal lengths can be different sensors.
                val physical = linkedMapOf<String, MutableList<Pair<String, CameraCharacteristics>>>()
                group.filter { logical(it.value) }.forEach { (parent, info) ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        info.physicalCameraIds.sorted().forEach { id ->
                            runCatching { manager.getCameraCharacteristics(id) }.getOrNull()?.let {
                                physical.getOrPut(id) { mutableListOf() }.add(parent to it)
                            }
                        }
                    }
                }
                val emitted = mutableSetOf<String>()
                physical.forEach { (id, routes) ->
                    val direct = devices[id]?.takeUnless(::logical)
                    val parent = if (direct != null) id else routes.first().first
                    val physicalId = if (direct != null) null else id
                    val primary = choice(parent, physicalId, direct ?: routes.first().second, facing, basePower)
                    var discovered = (if (direct != null) modesFor(id, null) else emptyList()) +
                        routes.flatMap { (logicalId, _) -> modesFor(logicalId, id) }
                    // Logical streams may work where a pinned physical output fails.
                    // Normal recording probes require reported physical identity; high-speed
                    // routes may also use the existing unique live optical verification.
                    routes.forEach { (logicalId,_) ->
                        val parentInfo=devices.getValue(logicalId)
                        val signatures=parentInfo.physicalCameraIds.associateWith { sensor ->
                            runCatching { sensorSignature(manager.getCameraCharacteristics(sensor)) }.getOrNull()
                        }
                        if(Build.VERSION.SDK_INT>=29 &&
                            android.hardware.camera2.CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID in parentInfo.availableCaptureResultKeys &&
                            CameraLensIdentity.uniqueMatch(sensorSignature(parentInfo),signatures)==id) {
                            discovered += modesFor(logicalId,null).filter { it.highSpeed || it.runtimeProbe }.map {
                                it.copy(expectedPhysicalId=id,evidence=if(it.runtimeProbe)
                                    "logical recording runtime probe; physical ID and measured FPS required"
                                    else "logical high-speed route; physical ID or unique live optical verification required")
                            }
                        }
                        if(Build.VERSION.SDK_INT>=30 &&
                            android.hardware.camera2.CaptureRequest.CONTROL_ZOOM_RATIO in parentInfo.availableCaptureRequestKeys) {
                            parentInfo.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { range ->
                                discovered += CameraLogicalHighSpeedRoute.candidates(logicalId,id,
                                    sensorSignature(parentInfo),signatures,range.lower,range.upper,
                                    modesFor(logicalId,null))
                            }
                        }
                    }
                    result += primary.copy(modes = discovered.filter(CameraStreamLimits::accepts),
                        discoveredModes = discovered)
                    emitted += id
                }
                group.forEach { (id, info) ->
                    if (id !in emitted && !logical(info)) {
                        result += choice(id, null, info, facing, basePower)
                    }
                }
            }
        return result.sortedWith(compareBy<LensChoice> { facingOrder(it.facing) }
            .thenBy { it.opticalScale }.thenBy { it.id })
    }

    private fun sensorSignature(info: CameraCharacteristics): CameraLensIdentity.Signature? {
        val focal=info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: return null
        val sensor=info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val pixels=info.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE) ?: return null
        val facing=info.get(CameraCharacteristics.LENS_FACING) ?: return null
        return CameraLensIdentity.Signature(focal,sensor.width,sensor.height,pixels.width,pixels.height,facing)
    }

    private fun logical(info: CameraCharacteristics): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in
            (info.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())

    private fun focal(info: CameraCharacteristics): Float? =
        info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()

    private fun choice(cameraId: String, physicalId: String?, info: CameraCharacteristics,
                       facing: String, basePower: Float?): LensChoice {
        val focal = focal(info)
        val scale = ratio(opticalPower(info, focal), basePower)
        val label = facing.replaceFirstChar { it.uppercase() }
        val description = "${formatScale(scale)}" + (focal?.let { " · ${formatFocal(it)} mm" } ?: " · ID ${physicalId ?: cameraId}")
        val discovered = modesFor(cameraId, physicalId)
        return LensChoice(
            id = if (physicalId == null) "$cameraId|zoom=1.0000" else "$cameraId|physical=$physicalId",
            cameraId = cameraId, zoomRatio = 1f, name = "$label · $description", facing = facing,
            focalLengthMm = focal,
            focalLengthsMm = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty(),
            opticalScale = scale, physicalCameraId = physicalId,
            manualFocus = (info.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) > 0f,
            logicalMultiCamera = logical(manager.getCameraCharacteristics(cameraId)),
            modes = discovered.filter(CameraStreamLimits::accepts), discoveredModes = discovered,
            advertisedCapabilities = vendorModes(physicalId ?: cameraId, info),
            hardwareSignature = "${sensorSignature(info)}|${info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList()}",
        )
    }

    fun resolve(selectionId: String?): LensChoice? = choices().firstOrNull { it.id == selectionId }
        ?: choices().firstOrNull { it.cameraId == selectionId && it.physicalCameraId == null }

    fun preferred(): LensChoice? = choices().filter { it.facing == "rear" && it.modes.isNotEmpty() }
        .minWithOrNull(compareBy<LensChoice> { abs(it.opticalScale - 1f) })
        ?: choices().firstOrNull { it.modes.isNotEmpty() }

    fun supports(selectionId: String?, width: Int, height: Int, fps: Int): Boolean =
        resolve(selectionId)?.modes?.any { it.width == width && it.height == height && it.fps == fps } == true

    fun profilesForSelection(selectionId: String?): List<String> =
        resolve(selectionId)?.modes?.map { it.token }.orEmpty()

    fun select(choice: LensChoice, width: Int, height: Int, fps: Int,
               bitrate: Int? = null): CameraMode? =
        selectFrom(choice, choice.modes, width, height, fps, bitrate)

    fun selectFrom(choice: LensChoice, modes: List<CameraMode>, width: Int, height: Int, fps: Int,
                   bitrate: Int? = null): CameraMode? {
        val preferred = mutableSetOf<String>()
        val eligible = modes.filter { mode ->
            val plan = bitrate?.let { CameraEncoder.select(mode.width, mode.height, mode.fps, it) }
            if (plan != null && CameraCompatibilityStore.preferred(choice.id, mode, plan)) preferred += mode.variant
            bitrate == null || plan != null
        }
        return CameraModePolicy.select(eligible, width, height, fps, preferred)
    }

    private fun vendorModes(id: String, info: CameraCharacteristics) = synchronized(vendorCache) {
        vendorCache.getOrPut(id) { CameraVendorCapabilities.read(info, id) }
    }

    fun characteristics(choice: LensChoice): CameraCharacteristics =
        manager.getCameraCharacteristics(choice.physicalCameraId ?: choice.cameraId)

    private fun modesFor(cameraId: String, physicalId: String?): List<CameraMode> = synchronized(modeCache) {
        modeCache.getOrPut("$cameraId/$physicalId") {
            runCatching {
                val info = manager.getCameraCharacteristics(physicalId ?: cameraId)
                val parent = manager.getCameraCharacteristics(cameraId)
                val map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?: return@runCatching emptyList()
                val parentMap = parent.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val ranges = info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
                val parentRanges = parent.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
                val parentSizes = parentMap?.getOutputSizes(MediaCodec::class.java)?.toSet().orEmpty()
                val highSpeedCapable=CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO in
                    (info.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()) &&
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO in
                    (parent.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())
                val highSpeedSizes = if(highSpeedCapable) runCatching { map.highSpeedVideoSizes.toSet() }.getOrDefault(emptySet()) else emptySet()
                // Some devices expose high-speed-only sizes outside the regular size table.
                val sizes = (map.getOutputSizes(MediaCodec::class.java).orEmpty().toSet() + highSpeedSizes)
                    .filter { physicalId == null || it in parentSizes || runCatching {
                        it in parentMap?.highSpeedVideoSizes.orEmpty()
                    }.getOrDefault(false) }
                val recording = CameraRecordingCapabilities.profiles(physicalId ?: cameraId)
                val result = mutableListOf<CameraMode>()
                sizes.sortedWith(compareBy<Size> { it.width }.thenBy { it.height }).forEach { size ->
                    val duration = runCatching { map.getOutputMinFrameDuration(MediaCodec::class.java, size) }
                        .getOrDefault(0L)
                    val hsRanges = if (size in highSpeedSizes) runCatching {
                        map.getHighSpeedVideoFpsRangesFor(size).toList()
                    }.getOrDefault(emptyList()) else emptyList()
                    val parentHs = if (physicalId == null) hsRanges else runCatching {
                        parentMap?.getHighSpeedVideoFpsRangesFor(size)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                    // Requests go to the opened device. A physical sensor's default AE table
                    // must not veto a legal parent request; its per-size timing still limits it.
                    val regularRanges = if (physicalId == null) ranges.toList() else parentRanges.toList()
                    val regular = regularRanges.map { CameraModeDiscovery.FpsRange(it.lower, it.upper) }
                    val fast = hsRanges.filter { it in parentHs }
                        .map { CameraModeDiscovery.FpsRange(it.lower, it.upper) }
                    val metadata = CameraModeDiscovery.modes(size.width, size.height, duration, regular, fast)
                    val profiled = CameraRecordingCapabilities.modes(size, recording, regularRanges, fast)
                    val queried = if (CameraStreamLimits.accepts(CameraMode(size.width, size.height, 30)))
                        CameraSessionCapabilities.modes(manager, cameraId, physicalId, size, regularRanges)
                        else emptyList()
                    val probes = CameraRuntimeProbePolicy.candidates(size.width, size.height, regular,
                        metadata + profiled + queried)
                    result += (metadata + profiled + queried + probes).map {
                        it.copy(routeCameraId = cameraId, routePhysicalId = physicalId)
                    }.filter { encoderSupports(StreamProfile(it.width, it.height, it.fps)) }
                }
                // Preserve variants; selection ranks fixed high-speed requests ahead of variable ones.
                result.distinctBy { it.variant }
            }.getOrDefault(emptyList())
        }
    }

    private fun encoderSupports(profile: StreamProfile): Boolean = synchronized(encoderCache) {
        encoderCache.getOrPut(profile) {
            CameraEncoder.supportsSize(profile.width, profile.height)
        }
    }

    private fun opticalPower(info: CameraCharacteristics, focal: Float?): Float? {
        val sensorWidth = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        if (focal == null || sensorWidth == null || sensorWidth <= 0f) return focal
        return focal / sensorWidth
    }

    private fun ratio(value: Float?, base: Float?): Float {
        if (value == null || base == null || value <= 0f || base <= 0f) return 1f
        return (value / base).coerceIn(0.05f, 100f)
    }

    private fun formatScale(value: Float): String {
        val rounded = if (abs(value - value.toInt()) < 0.06f) {
            value.toInt().toString()
        } else {
            "%.1f".format(java.util.Locale.US, value)
        }
        return "${rounded}×"
    }

    private fun formatFocal(value: Float): String =
        "%.1f".format(java.util.Locale.US, value)

    private fun facingName(value: Int?): String = when (value) {
        CameraCharacteristics.LENS_FACING_FRONT -> "front"
        CameraCharacteristics.LENS_FACING_BACK -> "rear"
        CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
        else -> "camera"
    }

    private fun facingOrder(value: String): Int = when (value) {
        "rear" -> 0
        "front" -> 1
        "external" -> 2
        else -> 3
    }

    companion object {
        private val permissionEpoch = java.util.concurrent.atomic.AtomicLong()
        /** Permission granted by a separate setup activity must refresh every cached catalogue. */
        fun permissionsChanged() { permissionEpoch.incrementAndGet() }
        // Shared between the activity and the two service catalog instances.
        private val availability=CameraModeAvailability()
        private val openedModes=java.util.concurrent.ConcurrentHashMap<String,List<CameraMode>>()
        private val rejectedModes = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
        fun profileToken(width: Int, height: Int, fps: Int): String =
            "${width}x${height}@$fps"
    }
}
