package com.adityavarma.phonecam_link

import android.hardware.camera2.CameraCharacteristics
import android.os.Build

data class CameraAdvertisedCapability(val sensorId: String, val width: Int, val height: Int,
    val minFps: Int, val maxFps: Int, val source: String) {
    fun asMap(routable: Boolean) = mapOf("sensorId" to sensorId, "width" to width, "height" to height,
        "minFps" to minFps, "maxFps" to maxFps, "source" to source,
        "status" to if (routable) "advertised_route_requires_capture_check" else "capture_adapter_required")
}

/** Typed vendor readers supplement the portable path. Unknown vendor formats are never guessed. */
object CameraVendorCapabilities {
    fun decodeSamsung(sensor: String, values: IntArray?): List<CameraAdvertisedCapability> {
        if (values == null || values.isEmpty() || values.size > 1024 || values.size % 5 != 0) return emptyList()
        val records = values.toList().chunked(5)
        if (records.any { it[0] <= 0 || it[1] <= 0 || it[2] <= 0 || it[2] > it[3] || it[3] > 1_000 }) return emptyList()
        return records.map { CameraAdvertisedCapability(sensor, it[0], it[1], it[2], it[3],
            CameraCapabilityProbe.SAMSUNG_HIGH_SPEED) }.distinct()
    }
    fun read(info: CameraCharacteristics, sensorId: String): List<CameraAdvertisedCapability> {
        if (!Build.MANUFACTURER.equals("samsung", true)) return emptyList()
        return runCatching {
            val key = if (Build.VERSION.SDK_INT >= 29)
                CameraCharacteristics.Key(CameraCapabilityProbe.SAMSUNG_HIGH_SPEED, IntArray::class.java)
            else {
                @Suppress("UNCHECKED_CAST")
                (info.keys.firstOrNull { it.name == CameraCapabilityProbe.SAMSUNG_HIGH_SPEED }
                    as? CameraCharacteristics.Key<IntArray>) ?: return emptyList()
            }
            decodeSamsung(sensorId, info.get(key))
        }.getOrDefault(emptyList())
    }
}
