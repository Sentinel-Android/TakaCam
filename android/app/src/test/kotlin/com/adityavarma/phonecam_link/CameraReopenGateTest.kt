package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraReopenGateTest {
    @Test fun fatalDeviceErrorRequiresSettlingBeforeTheNextMode() {
        val gate=CameraReopenGate();gate.coolDown(1000)
        assertEquals(1500L,gate.delayMs(1000))
        assertEquals(500L,gate.delayMs(2000))
        assertEquals(0L,gate.delayMs(2500))
    }
    @Test fun repeatedUnavailabilityBacksOffWithoutBusyLooping() {
        val gate=CameraReopenGate()
        assertEquals(250L,gate.unavailable(0))
        assertEquals(500L,gate.unavailable(250))
        assertEquals(1000L,gate.unavailable(750))
        assertEquals(2000L,gate.unavailable(1750))
        assertEquals(2000L,gate.unavailable(3750))
    }
    @Test fun hardwareWaitExpiresInsteadOfRestartingForever() {
        val gate=CameraReopenGate()
        gate.unavailable(1000)
        assertEquals(100L,gate.unavailable(20900))
        assertNull(gate.unavailable(21000))
        assertNull(gate.unavailable(31000))
    }
    @Test fun newFallbackMustNotShortenHalSettlingDelay() {
        val gate=CameraReopenGate();gate.coolDown(1000)
        assertEquals(1500L,gate.unavailable(1000))
    }
    @Test fun successfulCaptureOrNewEditStartsAFreshWaitBudget() {
        val gate=CameraReopenGate();gate.unavailable(0)
        assertNull(gate.unavailable(20000))
        gate.reset()
        assertEquals(0L,gate.delayMs(20000))
        assertEquals(250L,gate.unavailable(20000))
    }
    @Test fun availabilityAfterNineSecondsKeepsFhd60SelectableAndRetryBudgetUntouched() {
        val gate=CameraReopenGate();val recovery=CameraRecovery<CameraMode>(1)
        val modes=CameraModeAvailability();val sixty=CameraMode(1920,1080,60)
        val fast=CameraMode(1920,1080,120,true)
        modes.verify("main",sixty);recovery.succeeded(sixty);recovery.begin()
        modes.reject("main",fast)
        val fallback=recovery.failed(sixty)
        assertEquals(sixty,fallback.configuration)
        var now=0L
        while(now<9000) {
            recovery.waiting()
            now+=gate.unavailable(now)!!
        }
        assertEquals(listOf(sixty),modes.available("main",listOf(fast,sixty)))
        // Hardware reset never called failed(): the known working configuration can still restore.
        assertTrue(recovery.failed(sixty).restoring)
    }
}
