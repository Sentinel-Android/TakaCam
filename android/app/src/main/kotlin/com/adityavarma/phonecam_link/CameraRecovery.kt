package com.adityavarma.phonecam_link

/** Commit configurations only after actual video output, never just on session creation. */
class CameraRecovery<T>(private val retryLimit: Int = 6) {
    data class Next<T>(val configuration: T?, val restoring: Boolean = false)
    var working: T? = null
        private set
    var pending = false
        private set
    private var retries = 0
    private var restoring = false

    fun begin() { pending = true; retries = 0; restoring = false }
    fun waiting() { pending = true }
    fun abandon() { pending = false }
    fun succeeded(configuration: T) { working = configuration; pending = false }
    fun failed(fallback: T?, canRestore: (T) -> Boolean = { true }): Next<T> {
        pending = true
        if (!restoring && fallback != null && retries++ < retryLimit) return Next(fallback)
        if (!restoring && working?.let(canRestore) == true) {
            restoring = true
            return Next(working, true)
        }
        pending = false
        return Next(null)
    }
}
