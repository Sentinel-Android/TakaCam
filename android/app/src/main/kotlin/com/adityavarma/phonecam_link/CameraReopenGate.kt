package com.adityavarma.phonecam_link

/** Hardware downtime has its own bounded clock; it must never consume mode fallback attempts. */
class CameraReopenGate(private val timeoutMs: Long = 20_000) {
    private var startedMs: Long? = null
    private var notBeforeMs = 0L
    private var failures = 0
    fun reset() { startedMs = null; notBeforeMs = 0; failures = 0 }
    fun coolDown(nowMs: Long) { notBeforeMs = maxOf(notBeforeMs, nowMs + 1_500) }
    fun delayMs(nowMs: Long) = maxOf(0L, notBeforeMs - nowMs)
    fun unavailable(nowMs: Long): Long? {
        val start = startedMs ?: nowMs.also { startedMs = it }
        val remaining = timeoutMs - (nowMs - start)
        if (remaining <= 0) return null
        val backoff = minOf(2_000L, 250L shl failures.coerceAtMost(3))
        failures++
        notBeforeMs = maxOf(notBeforeMs, nowMs + minOf(backoff, remaining))
        return delayMs(nowMs)
    }
}
