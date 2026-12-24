package com.adityavarma.phonecam_link

/** Shared across manufacturers. Metadata is evidence; only an actual capture verifies a recipe. */
object CameraCompatibilityPolicy {
    const val PIPELINE_VERSION = 1
    const val MAX_ATTEMPTS = 24
    const val MAX_RUN_MS = 120_000L
    const val PROBE_BITRATE = 6_000_000

    fun retainSuccess(previouslyVerified: Boolean, outcome: String) =
        outcome == "verified" || (previouslyVerified && outcome != "wrong_lens")

    fun key(lens: String, mode: CameraMode, encoder: String, bitrate: Int, bitrateMode: Int) =
        "$lens|${mode.variant}|h264/surface/one-output|$encoder|$bitrate|$bitrateMode"

    fun verified(target: Int, measured: Double, identity: Boolean, outputSize: Boolean,
                 captureFailures: Int, elapsedMs: Long): Boolean = identity && outputSize &&
        captureFailures == 0 && elapsedMs >= 1_500 && measured.isFinite() &&
        measured >= target * 0.90 && measured <= target * 1.10

    /** Select a profile first, then its recipe; a saved route cannot override lens/size/FPS priority. */
    fun priority(mode: CameraMode): Int = when {
        mode.fps == 30 && mode.width == 1280 -> 0
        mode.fps == 60 -> 1
        mode.fps == 30 -> 2
        mode.fps == 24 -> 3
        else -> 4 // High-speed probes follow ordinary recording modes on every lens.
    }

    fun pending(modes: List<CameraMode>, attempted: Set<String>, verifiedTokens: Set<String>): List<CameraMode> =
        modes.filter { CameraStreamLimits.accepts(it) && it.variant !in attempted && it.token !in verifiedTokens }
            .distinctBy { it.variant }
            .sortedWith(compareBy<CameraMode> { priority(it) }
                .thenByDescending { it.width }.thenBy { it.minFps != it.fps }
                .thenBy { it.routeZoomRatio != null }.thenBy { it.routePhysicalId != null })

    fun pauseForRecovery(outcome: String) = outcome == "camera_error" || outcome == "camera_unavailable"

    /** Preserve lens fairness within each stage, even when their catalogues differ in length. */
    fun <T> interleave(queues: List<List<T>>, mode: (T) -> CameraMode): List<T> =
        (0 until (queues.maxOfOrNull { it.size } ?: 0))
            .flatMap { index -> queues.mapNotNull { it.getOrNull(index) } }
            .sortedBy { priority(mode(it)) }

    fun mayContinue(attempts: Int, elapsedMs: Long, consecutiveFailures: Int) =
        attempts < MAX_ATTEMPTS && elapsedMs < MAX_RUN_MS && consecutiveFailures < 3
}

/** Counts distinct encoder timestamps against both media time and real delivery time. */
class CameraCompatibilityRate {
    private var firstWall: Long? = null
    private var lastWall = 0L
    private val pts = sortedSetOf<Long>()
    @Synchronized fun frame(nowMs: Long, ptsUs: Long) {
        if (ptsUs < 0 || pts.size >= 2_000) return
        if (firstWall == null) firstWall = nowMs
        lastWall = nowMs
        pts.add(ptsUs)
    }
    @Synchronized fun elapsedMs(): Long = firstWall?.let { (lastWall - it).coerceAtLeast(0) } ?: 0
    @Synchronized fun fps(): Double {
        if (pts.size < 2 || elapsedMs() < 1_500) return 0.0
        val seconds = maxOf(elapsedMs() / 1000.0, (pts.last() - pts.first()) / 1_000_000.0)
        return (pts.size - 1) / seconds
    }
    @Synchronized fun frames(): Int = pts.size
}
