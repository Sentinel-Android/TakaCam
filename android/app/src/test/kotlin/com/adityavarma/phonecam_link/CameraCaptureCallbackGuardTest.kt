package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraCaptureCallbackGuardTest {
    private val owner=Any()
    private val device=Any()
    private fun guard(highSpeed: Boolean=true)=CameraCaptureCallbackGuard(owner,device,7,highSpeed)
    @Test fun normalSessionAcceptsItsOwnCallbacks() {
        assertTrue(guard(false).accepts(true,7,owner,device,owner,device))
    }
    @Test fun highSpeedInnerSessionCanDeliverLensIdentityForThePublicWrapper() {
        val inner=Any()
        assertTrue(guard().accepts(true,7,owner,device,inner,device))
    }
    @Test fun normalSessionDoesNotAcceptAnUnrelatedSession() {
        assertFalse(guard(false).accepts(true,7,owner,device,Any(),device))
    }
    @Test fun oldGenerationCannotVerifyTheLensOfANewStream() {
        assertFalse(guard().accepts(true,8,owner,device,Any(),device))
    }
    @Test fun oldOwnerCannotUpdateAReplacementSessionOnTheSameDevice() {
        assertFalse(guard().accepts(true,7,Any(),device,Any(),device))
    }
    @Test fun callbacksCannotUpdateAStoppedService() {
        assertFalse(guard().accepts(false,7,owner,device,Any(),device))
    }
    @Test fun reopeningTheSameCameraIdDoesNotReuseOldDeviceOwnership() {
        data class Device(val id: String)
        val first=Device("0");val reopened=Device("0")
        assertEquals(first,reopened)
        val guard=CameraCaptureCallbackGuard(owner,first,7,true)
        assertFalse(guard.accepts(true,7,owner,reopened,Any(),first))
        assertFalse(guard.accepts(true,7,owner,first,Any(),reopened))
    }
    @Test fun closingSessionCannotAcceptAnyFurtherCaptureResults() {
        assertFalse(guard().accepts(true,7,null,device,Any(),device))
        assertFalse(guard().accepts(true,7,owner,null,Any(),device))
    }
}
