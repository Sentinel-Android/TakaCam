package com.adityavarma.phonecam_link

/** An edit-local circuit breaker; device faults are never permanent capability evidence. */
class CameraHighSpeedRecovery {
    private val failedRoutes = mutableMapOf<String, MutableSet<String>>()
    private fun profile(lens: String, mode: CameraMode) = "$lens|${mode.token}"

    fun reset() = failedRoutes.clear()

    fun deviceError(lens: String, mode: CameraMode) {
        if (mode.fps > 60) failedRoutes.getOrPut(profile(lens, mode)) { mutableSetOf() }.add(mode.variant)
    }

    fun allows(lens: String, mode: CameraMode): Boolean =
        mode.fps <= 60 || failedRoutes[profile(lens, mode)].orEmpty().size < 2
}
