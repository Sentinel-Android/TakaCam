package com.adityavarma.phonecam_link

/** High-speed capture callbacks may name the framework's inner session, not its public wrapper. */
class CameraCaptureCallbackGuard(
    private val ownerSession: Any,
    private val ownerDevice: Any,
    private val ownerGeneration: Int,
    private val highSpeed: Boolean,
) {
    fun accepts(running: Boolean, generation: Int, activeSession: Any?, activeDevice: Any?,
        callbackSession: Any, callbackDevice: Any): Boolean =
        running && generation == ownerGeneration && activeSession === ownerSession &&
            activeDevice === ownerDevice && callbackDevice === ownerDevice &&
            (callbackSession === ownerSession || highSpeed)
}
