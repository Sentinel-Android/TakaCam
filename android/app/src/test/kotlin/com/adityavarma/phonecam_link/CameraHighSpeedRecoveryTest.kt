package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraHighSpeedRecoveryTest {
    private val pinned = CameraMode(1920,1080,120,true,routeCameraId="0",routePhysicalId="2")
    private val direct = pinned.copy(routeCameraId="2",routePhysicalId=null)
    private val logical = pinned.copy(routePhysicalId=null,expectedPhysicalId="2")

    @Test fun twoFaultingRoutesStopTheHighSpeedCycleButPreserveLensAndResolutionFallback() {
        val policy = CameraHighSpeedRecovery()
        policy.deviceError("wide",pinned)
        assertTrue(policy.allows("wide",direct))
        policy.deviceError("wide",direct)
        assertFalse(policy.allows("wide",logical))
        assertFalse(policy.allows("wide",logical.copy(minFps=30)))
        assertTrue(policy.allows("wide",CameraMode(1920,1080,60)))
        assertTrue(policy.allows("wide",CameraMode(3840,2160,60)))
        assertTrue(policy.allows("main",logical))
        assertTrue(policy.allows("wide",logical.copy(width=1280,height=720)))
    }
    @Test fun duplicateCallbacksDoNotConsumeTwoRoutesAndNewEditRestoresProbes() {
        val policy = CameraHighSpeedRecovery()
        repeat(3) { policy.deviceError("wide",pinned) }
        assertTrue(policy.allows("wide",logical))
        policy.deviceError("wide",direct)
        assertFalse(policy.allows("wide",logical))
        policy.reset()
        assertTrue(policy.allows("wide",logical))
    }
    @Test fun normalModeErrorsCannotDisableHighSpeedOrOtherNormalModes() {
        val policy = CameraHighSpeedRecovery()
        policy.deviceError("wide",pinned.copy(fps=60,minFps=60,highSpeed=false))
        policy.deviceError("wide",direct.copy(fps=60,minFps=60,highSpeed=false))
        assertTrue(policy.allows("wide",logical))
        assertTrue(policy.allows("wide",CameraMode(1920,1080,60)))
    }
}
