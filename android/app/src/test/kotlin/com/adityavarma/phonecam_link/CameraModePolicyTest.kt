package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraModePolicyTest {
    @Test fun savedSuccessPrefersOnlyAMatchingProfile() {
        val fixed = CameraMode(1920,1080,120,true,120,routeCameraId="logical")
        val saved = fixed.copy(minFps=30,routeCameraId="direct")
        assertEquals(saved,CameraModePolicy.select(listOf(fixed,saved),1920,1080,120,setOf(saved.variant)))
        val uhd = CameraMode(3840,2160,60)
        assertEquals(uhd,CameraModePolicy.select(listOf(saved,uhd),3840,2160,120,setOf(saved.variant)))
        val sixty = fixed.copy(fps=60,minFps=60,highSpeed=false)
        assertEquals(fixed,CameraModePolicy.select(listOf(sixty,fixed),1920,1080,120,setOf(sixty.variant)))
    }
    private val tele = listOf(CameraMode(1280,720,120,true), CameraMode(1920,1080,60),
        CameraMode(3840,2160,30), CameraMode(3840,2160,60))
    @Test fun lensChangeKeepsUhdAndDropsOnlyFps() {
        assertEquals("3840x2160@60", CameraModePolicy.select(tele,3840,2160,120)?.token)
    }
    @Test fun validModeIsUnchanged() {
        assertEquals("3840x2160@30", CameraModePolicy.select(tele,3840,2160,30)?.token)
    }
    @Test fun fpsEditKeepsResolution() {
        assertEquals("3840x2160@60", CameraModePolicy.select(tele,3840,2160,120)?.token)
    }
    @Test fun unsupportedSizeDownscalesBeforeFps() {
        assertEquals("1920x1080@60", CameraModePolicy.select(tele,2560,1440,60)?.token)
    }
    @Test fun unsupportedSizeKeepsLargestResolutionFirst() {
        val modes=listOf(CameraMode(1920,1080,30),CameraMode(1280,720,120,true))
        assertEquals("1920x1080@30",CameraModePolicy.select(modes,3840,2160,120)?.token)
    }
    @Test fun emptyModesFailClosed() { assertNull(CameraModePolicy.select(emptyList(),3840,2160,120)) }
    @Test fun unusualPhoneModesNeedNoDeviceConstants() {
        assertEquals("2560x1440@90", CameraModePolicy.select(listOf(CameraMode(2560,1440,90)),3840,2160,120)?.token)
    }
    @Test fun streamingChoicesRespectExistingPcProtocol() {
        assertFalse(CameraStreamLimits.accepts(CameraMode(2560,1440,90)))
        assertTrue(CameraStreamLimits.accepts(CameraMode(1280,720,24)))
        assertTrue(CameraStreamLimits.accepts(CameraMode(3840,2160,120,true)))
        assertFalse(CameraStreamLimits.accepts(CameraMode(7680,4320,120)))
        assertFalse(CameraStreamLimits.accepts(CameraMode(1920,1080,240,true)))
    }
    @Test fun referenceDeviceSwitchMatrix() {
        // User-provided Pro Video baseline: this fixture is not a production capability table.
        val main = listOf(CameraMode(3840,2160,60),CameraMode(3840,2160,120,true))
        for (maxRate in listOf(120,120,60,60,60)) {
            val modes = main.filter { it.fps <= maxRate }
            assertEquals(maxRate,CameraModePolicy.select(modes,3840,2160,120)?.fps)
        }
    }
    @Test fun fixedHighSpeedBeatsVariableNormal120() {
        val fixed=CameraMode(1920,1080,120,true,120)
        assertEquals(fixed,CameraModePolicy.select(listOf(CameraMode(1920,1080,120,false,30),fixed),1920,1080,120))
    }
    @Test fun fixedNormalBeatsVariableHighSpeed120() {
        val fixed=CameraMode(1920,1080,120,false,120)
        assertEquals(fixed,CameraModePolicy.select(listOf(CameraMode(1920,1080,120,true,30),fixed),1920,1080,120))
    }
}
