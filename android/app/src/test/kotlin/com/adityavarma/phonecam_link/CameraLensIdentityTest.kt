package com.adityavarma.phonecam_link
import org.junit.Assert.*
import org.junit.Test
class CameraLensIdentityTest {
    private val base=CameraLensIdentity.Signature(listOf(4.2f),6f,4f,4000,3000,1)
    @Test fun uniqueCompleteSignatureIdentifiesSensorWithoutZoomRatios() {
        assertEquals("sensor-q",CameraLensIdentity.uniqueMatch(base,mapOf("sensor-p" to base.copy(focalLengths=listOf(8.1f)),"sensor-q" to base)))
    }
    @Test fun equalFocalLengthWithDifferentGeometryCannotSelectLens() {
        assertNull(CameraLensIdentity.uniqueMatch(base,mapOf("sensor" to base.copy(sensorWidth=8f))))
    }
    @Test fun ambiguousAndIncompleteSignaturesFailClosed() {
        assertNull(CameraLensIdentity.uniqueMatch(base,mapOf("a" to base,"b" to base)))
        assertNull(CameraLensIdentity.uniqueMatch(base.copy(sensorWidth=0f),mapOf("a" to base)))
        assertNull(CameraLensIdentity.uniqueMatch(null,mapOf("a" to base)))
    }
    @Test fun logicalRouteCannotCommitWithoutCorrectPhysicalResult() {
        assertFalse(CameraLensIdentity.verified("sensor-q",null))
        assertFalse(CameraLensIdentity.verified("sensor-q","sensor-p"))
        assertTrue(CameraLensIdentity.verified("sensor-q","sensor-q"))
        assertTrue(CameraLensIdentity.verified(null,null))
    }
    @Test fun captureRecipeSurvivesTemporarilyEmptyLiveDiscovery() {
        val working=CameraMode(1920,1080,60,routeCameraId="logical",routePhysicalId="selected")
        val snapshot=listOf(working)
        val liveDiscovery=emptyList<CameraMode>()
        assertTrue(liveDiscovery.isEmpty())
        assertTrue(CameraCaptureRecipe.valid("lens","lens",snapshot,working,1920,1080,60))
    }
    @Test fun captureRecipeCannotChangeLensDimensionsOrRouteSilently() {
        val working=CameraMode(1920,1080,60,routeCameraId="logical",routePhysicalId="selected")
        assertFalse(CameraCaptureRecipe.valid("other","lens",listOf(working),working,1920,1080,60))
        assertFalse(CameraCaptureRecipe.valid("lens","lens",listOf(working),working,1280,720,60))
        assertFalse(CameraCaptureRecipe.valid("lens","lens",listOf(working),working.copy(routePhysicalId="other"),1920,1080,60))
    }
    @Test fun failed120RestartsLastWorkingRecipeDespiteUnavailableDiscovery() {
        val working=CameraMode(3840,2160,60,routeCameraId="logical",routePhysicalId="selected")
        val recovery=CameraRecovery<CameraMode>();recovery.succeeded(working);recovery.begin()
        val restored=recovery.failed(null).configuration
        assertTrue(CameraCaptureRecipe.valid("lens","lens",listOf(working),restored,3840,2160,60))
        recovery.succeeded(restored!!);assertFalse(recovery.pending)
    }

    @Test fun binnedPixelReadoutCanUseSameOpticsButStillRequiresActualSensorId() {
        assertEquals("sensor-q",CameraLensIdentity.uniqueMatch(base,mapOf("sensor-q" to base.copy(pixelWidth=8000,pixelHeight=6000))))
        assertFalse(CameraLensIdentity.verified("sensor-q",null))
    }
}
