package com.adityavarma.phonecam_link
import org.junit.Assert.*
import org.junit.Test
class CameraModeAvailabilityTest {
    private val fast=CameraMode(1920,1080,120,true,routeCameraId="logical",routePhysicalId="main")
    @Test fun failedPinnedRouteDoesNotRemoveVerifiedLogicalAlternative() {
        val modes=CameraModeAvailability();val logical=fast.copy(routePhysicalId=null,expectedPhysicalId="main")
        modes.reject("main",fast)
        assertEquals(listOf(logical),modes.available("main",listOf(fast,logical)))
    }
    @Test fun failedLensDoesNotCapWorkingFront120() {
        val modes=CameraModeAvailability();modes.reject("tele",fast)
        assertEquals(listOf(fast),modes.available("front",listOf(fast)))
    }
    @Test fun rejectionStaysSpecificToSizeAndRange() {
        val modes=CameraModeAvailability();val variable=fast.copy(minFps=30);val hd=fast.copy(width=1280,height=720)
        modes.reject("main",fast)
        assertEquals(listOf(variable,hd),modes.available("main",listOf(fast,variable,hd)))
    }
    @Test fun restoringWorkingRecipeMakesItAvailableAgain() {
        val modes=CameraModeAvailability();modes.reject("main",fast);modes.verify("main",fast)
        assertEquals(listOf(fast),modes.available("main",listOf(fast)))
        assertTrue(fast.variant in modes.verified("main"))
    }
    @Test fun newServiceCanRetryPriorFailedHardwareConfiguration() {
        val modes=CameraModeAvailability();modes.reject("main",fast);modes.resetFailures()
        assertEquals(listOf(fast),modes.available("main",listOf(fast)))
    }
    @Test fun failed120CannotErasePreviouslyVerifiedFhd60() {
        val modes=CameraModeAvailability();val sixty=fast.copy(fps=60,highSpeed=false,minFps=60)
        modes.verify("main",sixty)
        modes.reject("main",fast)
        // Even a later failure of 60 cannot revoke the earlier positive capability result.
        modes.reject("main",sixty)
        assertEquals(listOf(sixty),modes.available("main",listOf(fast,sixty)))
        assertTrue(sixty.variant in modes.verified("main"))
    }
}
