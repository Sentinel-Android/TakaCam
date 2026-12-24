package com.adityavarma.phonecam_link

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/** The same format checks are used for discovery and actual encoder creation. */
object CameraEncoder {
    private val codecs by lazy {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { it.isEncoder &&
            it.supportedTypes.any { type -> type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } }
            .sortedBy { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && it.isSoftwareOnly) 1 else 0 }
    }
    data class Plan(val name: String, val bitrate: Int, val bitrateMode: Int, val rateAdvertised: Boolean = true)

    fun resetRejected() { rejected.clear() }

    private val rejected = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun key(width: Int, height: Int, fps: Int, bitrate: Int, plan: Plan) =
        "$width/$height/$fps/$bitrate/${plan.name}/${plan.bitrateMode}"

    fun reject(width: Int, height: Int, fps: Int, bitrate: Int, plan: Plan) {
        rejected.add(key(width, height, fps, bitrate, plan))
    }

    fun restore(width: Int, height: Int, fps: Int, bitrate: Int, plan: Plan) {
        rejected.remove(key(width, height, fps, bitrate, plan))
    }

    fun select(width: Int, height: Int, fps: Int, bitrate: Int): Plan? =
        codecs.asSequence().flatMap { codec -> runCatching {
            val caps = codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val video = caps.videoCapabilities ?: return@runCatching emptyList<Plan>()
            val encoder = caps.encoderCapabilities ?: return@runCatching emptyList<Plan>()
            if (!video.isSizeSupported(width, height) ||
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface !in caps.colorFormats ||
                bitrate !in video.bitrateRange) return@runCatching emptyList<Plan>()
            listOf(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR).mapNotNull { mode ->
                if (!encoder.isBitrateModeSupported(mode)) return@mapNotNull null
                val advertised = video.areSizeAndRateSupported(width, height, fps.toDouble())
                // An explicitly discovered camera mode may be tested against conservative codec
                // rate metadata. Geometry, bitrate and surface requirements remain mandatory.
                if (!advertised && (Build.VERSION.SDK_INT < 29 || !codec.isHardwareAccelerated)) return@mapNotNull null
                val plan = Plan(codec.name, bitrate, mode, advertised)
                if (key(width, height, fps, bitrate, plan) in rejected) return@mapNotNull null
                val format = format(plan, width, height, fps)
                if (advertised && caps.isFormatSupported(format)) plan
                else if (!advertised) plan else null
            }
        }.getOrDefault(emptyList()).asSequence() }.sortedBy { !it.rateAdvertised }.firstOrNull()

    fun diagnostics(): List<Map<String, Any>> = codecs.map { codec -> runCatching {
        val caps = codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val video = caps.videoCapabilities ?: error("Missing video capabilities")
        mapOf("name" to codec.name, "widths" to video.supportedWidths.toString(),
            "heights" to video.supportedHeights.toString(), "fps" to video.supportedFrameRates.toString(),
            "bitrates" to video.bitrateRange.toString(),
            "perSizeRates" to listOf(1280 to 720,1920 to 1080,3840 to 2160).map { (width,height) ->
                mapOf("width" to width,"height" to height,
                    "advertisedRates" to runCatching { video.getSupportedFrameRatesFor(width,height).toString() }.getOrNull(),
                    "rateSupport" to listOf(24,30,60,120).associate { fps -> fps.toString() to
                        runCatching { video.areSizeAndRateSupported(width,height,fps.toDouble()) }.getOrDefault(false) })
            })
    }.getOrElse { mapOf("name" to codec.name, "error" to it.toString()) } }

    fun format(plan: Plan, width: Int, height: Int, fps: Int): MediaFormat =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, plan.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_BITRATE_MODE, plan.bitrateMode)
            // Optional decoder low-latency and operating-rate hints are not encoder requirements.
            // Configure exactly the format validated by discovery.
        }

    fun supportsSize(width: Int, height: Int): Boolean =
        codecs.any { codec -> runCatching {
            if (!codec.isEncoder || !codec.supportedTypes.any {
                it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) return@runCatching false
            val caps = codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val modes = caps.encoderCapabilities ?: return@runCatching false
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface in caps.colorFormats &&
                caps.videoCapabilities?.isSizeSupported(width, height) == true &&
                (modes.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) ||
                    modes.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR))
        }.getOrDefault(false) }
}
