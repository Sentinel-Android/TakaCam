package com.adityavarma.phonecam_link

import android.media.CamcorderProfile
import android.media.EncoderProfiles
import android.os.Build
import android.util.Range
import android.util.Size

/** Profiles are queried by exact sensor ID, never inherited from another lens. */
object CameraRecordingCapabilities {
    data class Profile(val width: Int, val height: Int, val fps: Int, val highSpeed: Boolean)
    fun profiles(cameraId: String): List<Profile> {
        val normal = listOf(CamcorderProfile.QUALITY_720P, CamcorderProfile.QUALITY_1080P,
            CamcorderProfile.QUALITY_2160P)
        val high = listOf(CamcorderProfile.QUALITY_HIGH_SPEED_720P,
            CamcorderProfile.QUALITY_HIGH_SPEED_1080P, CamcorderProfile.QUALITY_HIGH_SPEED_2160P)
        return (normal + high).flatMap { quality -> runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                CamcorderProfile.getAll(cameraId, quality)?.videoProfiles.orEmpty()
                    .filter { Build.VERSION.SDK_INT < 33 ||
                        (it.hdrFormat == EncoderProfiles.VideoProfile.HDR_NONE && it.bitDepth == 8) }
                    .map { Profile(it.width, it.height, it.frameRate, quality in high) }
            } else {
                val id = cameraId.toIntOrNull() ?: return@runCatching emptyList()
                if (!CamcorderProfile.hasProfile(id, quality)) return@runCatching emptyList()
                val profile = CamcorderProfile.get(id, quality)
                listOf(Profile(profile.videoFrameWidth, profile.videoFrameHeight,
                    profile.videoFrameRate, quality in high))
            }
        }.getOrDefault(emptyList()) }.distinct()
    }

    fun modes(size: Size, profiles: List<Profile>, ranges: List<Range<Int>>,
              highSpeed: List<CameraModeDiscovery.FpsRange>): List<CameraMode> =
        profiles.filter { it.width == size.width && it.height == size.height }.flatMap { profile ->
            if (profile.highSpeed) {
                highSpeed.filter { it.upper == profile.fps }.map {
                    CameraMode(size.width, size.height, it.upper, true, it.lower,
                        evidence = "recording profile + high-speed table")
                }
            } else ranges.filter { it.upper == profile.fps }.sortedBy { it.upper - it.lower }.map {
                CameraMode(size.width, size.height, it.upper, false, it.lower,
                    evidence = "SDR recording profile")
            }
        }
}
