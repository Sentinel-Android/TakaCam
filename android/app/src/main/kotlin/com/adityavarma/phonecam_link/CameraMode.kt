package com.adityavarma.phonecam_link

/** The FPS range and session type belong to a size, never to a lens globally. */
data class CameraMode(
    val width: Int,
    val height: Int,
    val fps: Int,
    val highSpeed: Boolean = false,
    val minFps: Int = fps,
    val routeCameraId: String? = null,
    val routePhysicalId: String? = null,
    val evidence: String = "stream metadata",
    val expectedPhysicalId: String? = null,
    val runtimeProbe: Boolean = false,
    val routeZoomRatio: Float? = null,
    val primePhysicalLens: Boolean = false,
) {
    val token: String get() = "${width}x${height}@$fps"
    val variant: String get() = "$token:${if (highSpeed) "highSpeed" else "regular"}:$minFps:${routeCameraId.orEmpty()}/${routePhysicalId.orEmpty()}:verify=${expectedPhysicalId.orEmpty()}" +
        (routeZoomRatio?.let { ":zoom=$it" } ?: "") +
        (if (primePhysicalLens) ":primeLens" else "")
    fun asMap(): Map<String, Any> = mapOf(
        "width" to width, "height" to height, "fps" to fps,
        "minFps" to minFps, "maxFps" to fps, "highSpeed" to highSpeed,
        "routeCameraId" to routeCameraId.orEmpty(), "routePhysicalId" to routePhysicalId.orEmpty(),
        "evidence" to evidence, "expectedPhysicalId" to expectedPhysicalId.orEmpty(),
        "runtimeProbe" to runtimeProbe,
        "routeZoomRatio" to (routeZoomRatio ?: 1f),
        "primePhysicalLens" to primePhysicalLens,
    )
}

object CameraModePolicy {
    /** Lens is fixed by the caller. Preserve resolution before FPS for every edit. */
    fun select(modes: List<CameraMode>, width: Int, height: Int, fps: Int,
               preferredVariants: Set<String> = emptySet()): CameraMode? {
        if (modes.isEmpty()) return null
        val ranked=modes.sortedWith(compareBy<CameraMode> { it.variant !in preferredVariants }
            .thenBy { it.minFps != it.fps }
            .thenBy { !(it.fps >= 120 && it.highSpeed) }
            .thenBy { it.routeZoomRatio != null }.thenBy { it.routePhysicalId != null })
        ranked.firstOrNull { it.width == width && it.height == height && it.fps == fps }
            ?.let { return it }
        val sameSize = ranked.filter { it.width == width && it.height == height }
        val candidates = if (sameSize.isNotEmpty()) sameSize else ranked
        // Prefer a size no larger than requested. Only increase when no downgrade exists.
        val smaller = candidates.filter { it.width <= width && it.height <= height }
        val sized = if (smaller.isNotEmpty()) {
            val area = smaller.maxOf { it.width.toLong() * it.height }
            smaller.filter { it.width.toLong() * it.height == area }
        } else {
            val area = candidates.minOf { it.width.toLong() * it.height }
            candidates.filter { it.width.toLong() * it.height == area }
        }
        return sized.filter { it.fps <= fps }.maxByOrNull { it.fps }
            ?: sized.minByOrNull { it.fps }
    }
}

/** Existing Windows protocol/shared-frame limits, independent of phone model. */
object CameraStreamLimits {
    fun accepts(mode: CameraMode): Boolean = (mode.width to mode.height) in setOf(1280 to 720, 1920 to 1080, 3840 to 2160) &&
        mode.fps in setOf(24, 30, 60, 120)
}
