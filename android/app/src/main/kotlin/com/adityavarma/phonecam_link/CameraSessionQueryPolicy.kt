package com.adityavarma.phonecam_link
object CameraSessionQueryPolicy {
    fun openedCandidates(ranges: List<CameraModeDiscovery.FpsRange>,canSetSessionFps: Boolean,
        frameRateAwareQuery: Boolean,current: CameraMode): List<CameraModeDiscovery.FpsRange> =
        if(!canSetSessionFps || !frameRateAwareQuery || current.highSpeed) emptyList() else ranges.filter {
            it.upper>current.fps && it.upper in setOf(60,120)
        }.distinct().sortedWith(compareBy({it.upper},{it.upper-it.lower}))

    fun candidates(ranges: List<CameraModeDiscovery.FpsRange>,canSetSessionFps: Boolean): List<CameraModeDiscovery.FpsRange> =
        (ranges.filter { it.upper in setOf(24,30,60,120) } +
            if (canSetSessionFps) listOf(24,30,60,120).map { CameraModeDiscovery.FpsRange(it,it) }
            else emptyList()).distinct().sortedWith(compareBy({it.upper},{it.upper-it.lower}))
}
