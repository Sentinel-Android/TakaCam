package com.adityavarma.phonecam_link

/** Pure metadata rules, independent of manufacturer and Android framework objects. */
object CameraModeDiscovery {
    data class FpsRange(val lower: Int, val upper: Int)
    fun modes(width: Int, height: Int, minFrameDurationNs: Long,
              regular: List<FpsRange>, highSpeed: List<FpsRange>): List<CameraMode> {
        val normal = regular.sortedBy { it.upper - it.lower }.distinct()
            .filter { it.lower > 0 && it.upper >= it.lower && minFrameDurationNs > 0L &&
                minFrameDurationNs <= (1_000_000_000.0 / it.upper + 1).toLong() }
            .map { CameraMode(width, height, it.upper, false, it.lower) }
        // A [30,240] preview range does not establish support for a 120 FPS stream.
        val fast = highSpeed.filter { it.lower > 0 && it.lower <= it.upper && it.upper >= 120 }
            .sortedBy { it.upper - it.lower }
            .map { CameraMode(width, height, it.upper, true, it.lower) }
        return (normal + fast).distinctBy { it.variant }
    }
}
