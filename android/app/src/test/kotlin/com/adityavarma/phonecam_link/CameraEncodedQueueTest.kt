package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean

class CameraEncodedQueueTest {
    private val queue = LinkedBlockingDeque<String>(2)
    private val waiting = AtomicBoolean(false)
    private fun offer(frame: String, key: Boolean = false, config: Boolean = false) =
        CameraEncodedQueue.offer(queue, waiting, frame, config, key)

    @Test fun overflowAtKeyframeRetainsItsFollowingInterframes() {
        offer("oldP1"); offer("oldP2")
        val result = offer("IDR", key = true)
        assertEquals(CameraEncodedQueue.Outcome.OVERFLOW_KEYFRAME_KEPT, result)
        assertFalse(result.requestKeyFrame); assertFalse(waiting.get())
        assertEquals(CameraEncodedQueue.Outcome.ENQUEUED, offer("followingP"))
        assertEquals(listOf("IDR", "followingP"), queue.toList())
    }
    @Test fun predictiveOverflowRequiresNewKeyframeBeforeDependentFrames() {
        offer("oldP1"); offer("oldP2")
        assertTrue(offer("lostP").requestKeyFrame)
        assertTrue(queue.isEmpty()); assertTrue(waiting.get())
        assertEquals(CameraEncodedQueue.Outcome.WAITING_FOR_KEYFRAME, offer("dependentP"))
        offer("IDR", key = true); offer("newP")
        assertEquals(listOf("IDR", "newP"), queue.toList())
    }
    @Test fun configurationOverflowKeepsHeadersButDoesNotCountAsKeyframe() {
        offer("oldP1"); offer("oldP2")
        assertTrue(offer("SPS-PPS", config = true).requestKeyFrame)
        assertTrue(waiting.get()); assertEquals(listOf("SPS-PPS"), queue.toList())
        offer("dependentP"); assertEquals(listOf("SPS-PPS"), queue.toList())
        offer("IDR", key = true); assertFalse(waiting.get())
        assertEquals(listOf("SPS-PPS", "IDR"), queue.toList())
    }
    @Test fun waitingFramesDoNotTriggerRepeatedSyncRequests() {
        waiting.set(true)
        repeat(10) {
            assertFalse(offer("P$it").requestKeyFrame)
            assertTrue(queue.isEmpty())
        }
    }
    @Test fun healthyQueueKeepsFifoWithoutChangingItsCapacity() {
        assertFalse(offer("IDR", key = true).requestKeyFrame)
        assertFalse(offer("P").requestKeyFrame)
        assertEquals(0, queue.remainingCapacity())
        assertEquals("IDR", queue.pollFirst()); assertEquals("P", queue.pollFirst())
    }
    @Test fun aNewKeyframeEndsAnExistingRecoveryWait() {
        waiting.set(true); offer("SPS-PPS", config = true)
        offer("IDR", key = true); assertFalse(waiting.get())
        assertEquals("SPS-PPS", queue.pollFirst())
        assertEquals(CameraEncodedQueue.Outcome.ENQUEUED, offer("followingP"))
        assertEquals(listOf("IDR", "followingP"), queue.toList())
    }
    @Test fun slowClientRecoveryDoesNotGateAnotherClient() {
        val other = LinkedBlockingDeque<String>(2); val otherWaiting = AtomicBoolean(false)
        offer("oldP1"); offer("oldP2"); assertTrue(offer("lostP").requestKeyFrame)
        assertEquals(CameraEncodedQueue.Outcome.ENQUEUED,
            CameraEncodedQueue.offer(other, otherWaiting, "P", false, false))
        assertFalse(otherWaiting.get()); assertEquals(listOf("P"), other.toList())
        assertTrue(waiting.get())
    }
    @Test fun transportResetDuringKeyframeInsertionIsNotOverwritten() {
        val transportWaiting = AtomicBoolean(false)
        val resettingQueue = object : LinkedBlockingDeque<String>(1) {
            override fun offerLast(frame: String): Boolean {
                val kept = super.offerLast(frame)
                if (frame == "IDR" && kept) transportWaiting.set(true)
                return kept
            }
        }
        resettingQueue.offerLast("oldP")
        CameraEncodedQueue.offer(resettingQueue, transportWaiting, "IDR", false, true)
        assertTrue(transportWaiting.get())
    }
}
