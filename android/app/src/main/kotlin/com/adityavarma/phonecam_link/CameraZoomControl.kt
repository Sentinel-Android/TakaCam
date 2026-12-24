package com.adityavarma.phonecam_link

import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.os.Build
import kotlin.math.roundToInt

object CameraZoomControl {
    fun apply(info: CameraCharacteristics, physicalId: String?, mode: CameraMode?,
        zoom: Float, builder: CaptureRequest.Builder) {
        if (physicalId != null) return
        if (Build.VERSION.SDK_INT >= 30) {
            val range = info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (range != null) {
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO,
                    (mode?.routeZoomRatio ?: zoom).coerceIn(range.lower, range.upper))
                builder.set(CaptureRequest.SCALER_CROP_REGION,
                    if (mode?.primePhysicalLens == true)
                        info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) else null)
                if (mode?.primePhysicalLens == true && Build.VERSION.SDK_INT >= 36 &&
                    CaptureRequest.CONTROL_ZOOM_METHOD in info.availableCaptureRequestKeys) {
                    builder.set(CaptureRequest.CONTROL_ZOOM_METHOD, CaptureRequest.CONTROL_ZOOM_METHOD_ZOOM_RATIO)
                }
                return
            }
        }
        val sensor = info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val maxZoom = info.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val applied = zoom.coerceIn(1f, maxZoom)
        val width = (sensor.width() / applied).roundToInt().coerceAtLeast(2)
        val height = (sensor.height() / applied).roundToInt().coerceAtLeast(2)
        val left = sensor.left + (sensor.width() - width) / 2
        val top = sensor.top + (sensor.height() - height) / 2
        builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + width, top + height))
    }
    fun request(request: CaptureRequest): Map<String, Any?> = mapOf(
        "requestedZoomRatio" to if (Build.VERSION.SDK_INT >= 30) request.get(CaptureRequest.CONTROL_ZOOM_RATIO) else null,
        "requestedZoomMethod" to if (Build.VERSION.SDK_INT >= 36) request.get(CaptureRequest.CONTROL_ZOOM_METHOD) else null,
        "requestedCropRegion" to request.get(CaptureRequest.SCALER_CROP_REGION)?.toShortString())
    fun evidence(request: CaptureRequest, result: CaptureResult): Map<String, Any?> = this.request(request) + mapOf(
        "reportedZoomRatio" to if (Build.VERSION.SDK_INT >= 30) result.get(CaptureResult.CONTROL_ZOOM_RATIO) else null,
        "reportedZoomMethod" to if (Build.VERSION.SDK_INT >= 36) result.get(CaptureResult.CONTROL_ZOOM_METHOD) else null,
        "reportedCropRegion" to result.get(CaptureResult.SCALER_CROP_REGION)?.toShortString())
}
