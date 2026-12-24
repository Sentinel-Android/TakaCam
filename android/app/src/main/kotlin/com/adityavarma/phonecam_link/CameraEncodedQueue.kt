package com.adityavarma.phonecam_link

import java.util.concurrent.BlockingDeque
import java.util.concurrent.atomic.AtomicBoolean

/** The encoder is the producer; each sender independently consumes its bounded queue. */
object CameraEncodedQueue {
    enum class Outcome(val requestKeyFrame: Boolean) {
        ENQUEUED(false), WAITING_FOR_KEYFRAME(false),
        OVERFLOW_NEEDS_KEYFRAME(true), OVERFLOW_KEYFRAME_KEPT(false),
    }

    fun <T> offer(queue: BlockingDeque<T>, waiting: AtomicBoolean, frame: T,
                  isConfig: Boolean, isKeyFrame: Boolean): Outcome {
        if (waiting.get() && !isConfig && !isKeyFrame) return Outcome.WAITING_FOR_KEYFRAME
        if (isKeyFrame) waiting.set(false)
        if (queue.offerLast(frame)) return Outcome.ENQUEUED

        queue.clear()
        val kept = (isConfig || isKeyFrame) && queue.offerLast(frame)
        // The queued keyframe already starts a decodable chain. Waiting for a second
        // keyframe here would discard its following interframes and cause a needless pause.
        val recovered = isKeyFrame && kept
        // The keyframe cleared this flag before insertion. Do not clear it again:
        // a concurrent transport reset may have requested a fresh recovery meanwhile.
        if (!recovered) waiting.set(true)
        return if (recovered) Outcome.OVERFLOW_KEYFRAME_KEPT else Outcome.OVERFLOW_NEEDS_KEYFRAME
    }
}
