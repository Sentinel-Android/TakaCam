package com.adityavarma.phonecam_link

/** Process-local results are specific to the lens, exact mode, and capture route. */
class CameraModeAvailability {
    private val failed=java.util.concurrent.ConcurrentHashMap<String,MutableSet<String>>()
    private val confirmed=java.util.concurrent.ConcurrentHashMap<String,MutableSet<String>>()
    fun reject(lens: String,mode: CameraMode) {
        // A later runtime failure may skip this route for this edit, but cannot erase
        // a mode whose real video output has already been verified in this process.
        if(mode.variant in confirmed[lens].orEmpty()) return
        failed.computeIfAbsent(lens) { java.util.concurrent.ConcurrentHashMap.newKeySet() }.add(mode.variant) }
    fun restore(lens: String,mode: CameraMode) { failed[lens]?.remove(mode.variant) }
    fun verify(lens: String,mode: CameraMode) {
        restore(lens,mode);confirmed.computeIfAbsent(lens) { java.util.concurrent.ConcurrentHashMap.newKeySet() }.add(mode.variant)
    }
    fun available(lens: String,modes: List<CameraMode>)=modes.filter { it.variant !in failed[lens].orEmpty() }
    fun verified(lens: String)=confirmed[lens]?.toList().orEmpty()
    fun resetFailures() { failed.clear() }
}
