package com.adityavarma.phonecam_link

/** Advertised AE ranges are candidates, not proof of per-size recording support. */
object CameraRuntimeProbePolicy {
    fun candidates(width: Int, height: Int, advertised: List<CameraModeDiscovery.FpsRange>,
                   established: List<CameraMode>): List<CameraMode> {
        val baseline = established.filter { !it.highSpeed && it.width == width && it.height == height }
        if (baseline.isEmpty() || !CameraStreamLimits.accepts(CameraMode(width, height, 30))) return emptyList()
        val maximum = baseline.maxOf { it.fps }
        return advertised.filter { it.lower > 0 && it.lower <= it.upper &&
            it.upper in setOf(60, 120) && it.upper > maximum }
            .distinct().sortedBy { it.upper - it.lower }.map {
                CameraMode(width, height, it.upper, false, it.lower, runtimeProbe = true,
                    evidence = "advertised AE range; per-size FPS requires measured runtime verification")
            }
    }
}
