package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraRecoveryTest {
    @Test fun rejected120KeepsUhdAndRestoresFeedAt60() {
        val r=CameraRecovery<CameraMode>()
        val working=CameraMode(3840,2160,60)
        r.succeeded(working);r.begin()
        assertEquals(working,r.working)
        assertTrue(r.pending)
        assertEquals(working,r.failed(working).configuration)
        r.succeeded(working)
        assertFalse(r.pending)
    }
    @Test fun unsupportedUhdRestoresLastWorkingConfiguration() {
        val r=CameraRecovery<String>()
        r.succeeded("physical3x:FHD60:6Mbps");r.begin()
        val result=r.failed(null)
        assertTrue(result.restoring)
        assertEquals("physical3x:FHD60:6Mbps",result.configuration)
        assertTrue(r.pending)
        r.succeeded(result.configuration!!)
        assertFalse(r.pending)
    }
    @Test fun failedRollbackTerminatesInsteadOfLooping() {
        val r=CameraRecovery<String>();r.succeeded("working");r.begin()
        r.failed(null)
        assertNull(r.failed("another").configuration)
        assertFalse(r.pending)
    }
    @Test fun retriesAreBoundedEvenWithUnlimitedAdvertisedAlternatives() {
        val r=CameraRecovery<Int>(2);r.succeeded(0);r.begin()
        assertFalse(r.failed(1).restoring)
        assertFalse(r.failed(2).restoring)
        assertTrue(r.failed(3).restoring)
        assertNull(r.failed(4).configuration)
    }
    @Test fun failedInitialStartHasNoInventedWorkingConfiguration() {
        val r=CameraRecovery<String>();r.begin()
        assertNull(r.failed(null).configuration)
        assertFalse(r.pending)
        assertNull(r.working)
    }
    @Test fun newEditResetsTheRetryBudget() {
        val r=CameraRecovery<Int>(1);r.succeeded(0);r.begin();r.failed(1);r.failed(2)
        r.succeeded(0);r.begin()
        assertEquals(3,r.failed(3).configuration)
        assertTrue(r.pending)
    }
    @Test fun failedNewLensNeverRestoresAnotherLens() {
        val r=CameraRecovery<String>();r.succeeded("main:UHD120");r.begin()
        assertNull(r.failed(null) { it.startsWith("tele:") }.configuration)
        assertFalse(r.pending)
    }
    @Test fun hardwareDowntimeDoesNotConsumeModeFallbackOrLoseWorkingRecipe() {
        val r=CameraRecovery<String>(1);r.succeeded("main:FHD60");r.begin()
        repeat(20) { r.waiting() }
        assertTrue(r.pending)
        val next=r.failed("main:FHD60")
        assertFalse(next.restoring)
        assertEquals("main:FHD60",next.configuration)
        r.succeeded(next.configuration!!)
        assertFalse(r.pending)
    }
    @Test fun abandonedHardwareWaitAllowsAnotherUserEdit() {
        val r=CameraRecovery<String>();r.succeeded("main:FHD60");r.waiting();r.abandon()
        assertFalse(r.pending)
        assertEquals("main:FHD60",r.working)
        r.begin();assertTrue(r.pending)
    }
}
