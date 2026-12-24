package com.adityavarma.phonecam_link

/** A logical route is eligible only for a unique, complete optical signature match. */
object CameraLensIdentity {
    data class Signature(val focalLengths: List<Float>, val sensorWidth: Float,
        val sensorHeight: Float, val pixelWidth: Int, val pixelHeight: Int, val facing: Int) {
        fun complete() = focalLengths.isNotEmpty() && focalLengths.all { it.isFinite() && it>0 } &&
            sensorWidth.isFinite() && sensorWidth>0 && sensorHeight.isFinite() && sensorHeight>0 &&
            pixelWidth>0 && pixelHeight>0
    }
    fun uniqueMatch(logical: Signature?, physical: Map<String,Signature?>): String? {
        if(logical?.complete()!=true) return null
        return physical.filterValues { it?.complete()==true &&
            it.focalLengths==logical.focalLengths && it.sensorWidth==logical.sensorWidth &&
            it.sensorHeight==logical.sensorHeight && it.facing==logical.facing
            // Logical and physical metadata can describe different binned pixel readouts.
            // Live physical-ID or unique optical evidence, never this static match alone, commits the route.
        }.keys.singleOrNull()
    }
    fun verified(expected: String?, actual: String?): Boolean = expected==null || expected==actual
}

/** Validate an immutable selected recipe, including restoration after a fatal device error. */
object CameraCaptureRecipe {
    fun valid(selection: String, choiceId: String, available: List<CameraMode>, mode: CameraMode?,
        width: Int, height: Int, fps: Int): Boolean = selection==choiceId && mode!=null &&
        mode.width==width && mode.height==height && mode.fps==fps && available.any { it.variant==mode.variant }
}
