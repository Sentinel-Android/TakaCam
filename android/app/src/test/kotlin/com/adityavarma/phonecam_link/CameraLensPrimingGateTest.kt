package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraLensPrimingGateTest {
    private val mode = CameraMode(1920,1080,120,true,routeCameraId="logical",
        expectedPhysicalId="wide",routeZoomRatio=0.5f,primePhysicalLens=true,runtimeProbe=true)
    @Test fun unverifiedZoomCannotStartHighSpeed() {
        val gate=CameraLensPrimingGate(0)
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.observe(false,false,400))
        assertEquals(CameraLensPrimingGate.Action.FAIL,gate.closed())
    }
    @Test fun verifiedLensMustCloseNormalSessionBeforeTransition() {
        val gate=CameraLensPrimingGate(0)
        assertEquals(CameraLensPrimingGate.Action.CLOSE,gate.observe(true,false,200))
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.observe(true,false,250))
        assertEquals(CameraLensPrimingGate.Action.START_HIGH_SPEED,gate.closed())
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.closed())
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.timeout(5000))
    }
    @Test fun wrongLensCannotTransferOwnership() {
        val gate=CameraLensPrimingGate(0)
        assertEquals(CameraLensPrimingGate.Action.FAIL,gate.observe(false,true,1000))
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.observe(true,false,1100))
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.closed())
    }
    @Test fun timeoutBoundsBothCaptureAndClose() {
        val waiting=CameraLensPrimingGate(10)
        assertEquals(CameraLensPrimingGate.Action.NONE,waiting.timeout(2009))
        assertEquals(CameraLensPrimingGate.Action.FAIL,waiting.timeout(2010))
        val closing=CameraLensPrimingGate(0)
        closing.observe(true,false,100)
        assertEquals(CameraLensPrimingGate.Action.FAIL,closing.timeout(2000))
        assertEquals(CameraLensPrimingGate.Action.NONE,closing.closed())
    }
    @Test fun evidenceAtDeadlineDoesNotReviveExpiredAttempt() {
        assertEquals(CameraLensPrimingGate.Action.FAIL,CameraLensPrimingGate(0).observe(true,false,2000))
    }
    @Test fun failureAndLateCallbacksAreIdempotent() {
        val gate=CameraLensPrimingGate(0)
        assertEquals(CameraLensPrimingGate.Action.FAIL,gate.fail())
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.fail())
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.timeout(3000))
        assertEquals(CameraLensPrimingGate.Action.NONE,gate.closed())
    }
    @Test fun startupUsesOnlyAnAdvertisedSameSizeRegularRate() {
        val modes=listOf(CameraMode(1920,1080,30),CameraMode(1920,1080,60),CameraMode(1280,720,30))
        val selected=CameraLensPrimingPolicy.warmup(mode,modes)!!
        assertEquals(30,selected.fps)
        assertEquals(1920,selected.width)
        assertEquals("wide",selected.expectedPhysicalId)
        assertEquals("logical",selected.routeCameraId)
        assertEquals(0.5f,selected.routeZoomRatio)
        assertFalse(selected.primePhysicalLens)
    }
    @Test fun startupCannotInventNormalRateOrBorrowAnotherResolution() {
        assertNull(CameraLensPrimingPolicy.warmup(mode,listOf(CameraMode(1920,1080,60),CameraMode(1280,720,30))))
        assertNull(CameraLensPrimingPolicy.warmup(mode,listOf(CameraMode(1920,1080,30,runtimeProbe=true))))
        assertNull(CameraLensPrimingPolicy.warmup(mode,listOf(CameraMode(1920,1080,120,true))))
    }
    @Test fun ordinaryAndPinnedRecipesNeverEnterPriming() {
        val normal=listOf(CameraMode(1920,1080,30))
        assertNull(CameraLensPrimingPolicy.warmup(mode.copy(highSpeed=false),normal))
        assertNull(CameraLensPrimingPolicy.warmup(mode.copy(primePhysicalLens=false),normal))
        assertNull(CameraLensPrimingPolicy.warmup(mode.copy(routePhysicalId="wide"),normal))
        assertNull(CameraLensPrimingPolicy.warmup(mode.copy(expectedPhysicalId=null),normal))
        assertNull(CameraLensPrimingPolicy.warmup(mode.copy(routeZoomRatio=null),normal))
    }
}
