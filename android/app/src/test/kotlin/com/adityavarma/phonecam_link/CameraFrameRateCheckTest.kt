package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraFrameRateCheckTest {
    private fun deliver(target: Int, wallRate: Int, ptsRate: Int = wallRate): CameraFrameRateCheck.Result {
        val check = CameraFrameRateCheck(target)
        for (i in 0..(wallRate * 7)) {
            val result = check.frame(i * 1000L / wallRate, i * 1_000_000L / ptsRate)
            if (result != CameraFrameRateCheck.Result.WAITING) return result
        }
        return CameraFrameRateCheck.Result.WAITING
    }
    @Test fun genuine120IsAccepted() { assertEquals(CameraFrameRateCheck.Result.PASSED, deliver(120,120)) }
    @Test fun genuine60IsAccepted() { assertEquals(CameraFrameRateCheck.Result.PASSED, deliver(60,60)) }
    @Test fun sixtyFramesCannotMasqueradeAs120() { assertEquals(CameraFrameRateCheck.Result.TOO_SLOW, deliver(120,60)) }
    @Test fun fakeCodecTimestampsCannotMasqueradeAs120() { assertEquals(CameraFrameRateCheck.Result.TOO_SLOW, deliver(120,60,120)) }
    @Test fun bufferedBurstCannotMasqueradeAs120() { assertEquals(CameraFrameRateCheck.Result.TOO_SLOW, deliver(120,120,60)) }
    @Test fun startupFrameAloneDoesNotCommitHighSpeedMode() {
        assertEquals(CameraFrameRateCheck.Result.WAITING, CameraFrameRateCheck(120).frame(0,0))
    }
    @Test fun startupSlowFramesAgeOut() {
        val check=CameraFrameRateCheck(120)
        var result=CameraFrameRateCheck.Result.WAITING
        for(i in 0..120) check.frame(i*1000L/60,i*1_000_000L/60)
        for(i in 1..360) {
            result=check.frame(2000+i*1000L/120,2_000_000+i*1_000_000L/120)
            if(result!=CameraFrameRateCheck.Result.WAITING) break
        }
        assertEquals(CameraFrameRateCheck.Result.PASSED,result)
    }
    @Test fun duplicatePtsCannotInflateRate() {
        val check=CameraFrameRateCheck(120)
        var result=CameraFrameRateCheck.Result.WAITING
        for(i in 0..720) {
            result=check.frame(i*1000L/120,0)
            if(result!=CameraFrameRateCheck.Result.WAITING) break
        }
        assertEquals(CameraFrameRateCheck.Result.TOO_SLOW,result)
    }
    @Test fun reorderedPresentationTimesAreAccepted() {
        val check=CameraFrameRateCheck(120)
        var result=CameraFrameRateCheck.Result.WAITING
        val order=listOf(0,2,1)
        for(i in 0..720) {
            val pts=(i/3*3+order[i%3])*1_000_000L/120
            result=check.frame(i*1000L/120,pts)
            if(result!=CameraFrameRateCheck.Result.WAITING) break
        }
        assertEquals(CameraFrameRateCheck.Result.PASSED,result)
    }
}
