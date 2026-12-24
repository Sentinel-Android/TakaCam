package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraCompatibilityPolicyTest {
    private val mode = CameraMode(1920, 1080, 120, true, routeCameraId = "rear", expectedPhysicalId = "wide")
    private fun accepted(fps: Double, lens: Boolean = true, size: Boolean = true, failures: Int = 0, elapsed: Long = 2200) =
        CameraCompatibilityPolicy.verified(120, fps, lens, size, failures, elapsed)

    @Test fun mainAt120CannotVerifyAnUltraWideRecipe() {
        assertFalse(accepted(119.38, lens = false))
        assertFalse(accepted(60.0))
        assertTrue(accepted(119.38))
    }
    @Test fun missingOutputShortSamplesAndCaptureFailuresNeverVerify() {
        assertFalse(accepted(120.0, size = false))
        assertFalse(accepted(120.0, failures = 1))
        assertFalse(accepted(120.0, elapsed = 1499))
        assertFalse(accepted(Double.NaN))
        assertFalse(accepted(Double.POSITIVE_INFINITY))
        assertFalse(accepted(240.0))
    }
    @Test fun lowFrameRatesAreMeasuredToo() {
        assertFalse(CameraCompatibilityPolicy.verified(30, 15.0, true, true, 0, 2200))
        assertTrue(CameraCompatibilityPolicy.verified(24, 23.98, true, true, 0, 2200))
    }
    @Test fun aSavedRecipeIsSpecificToLensRouteEncoderAndBitrate() {
        fun key(lens: String = "wide", m: CameraMode = mode, encoder: String = "hardware.avc", bitrate: Int = 6_000_000,
                bitrateMode: Int = 2) = CameraCompatibilityPolicy.key(lens, m, encoder, bitrate, bitrateMode)
        val base = key()
        for (different in listOf(key(lens = "main"), key(m = mode.copy(routePhysicalId = "wide")),
            key(m = mode.copy(routeZoomRatio = 0.6f)), key(m = mode.copy(primePhysicalLens = true)),
            key(m = mode.copy(minFps = 30)), key(encoder = "software.avc"), key(bitrate = 50_000_000), key(bitrateMode = 1))) {
            assertNotEquals(base, different)
        }
    }
    @Test fun temporaryFailuresRetainPastSuccessButWrongLensRevokesIt() {
        for (outcome in listOf("unverified", "cancelled", "camera_error", "camera_unavailable")) {
            assertTrue(CameraCompatibilityPolicy.retainSuccess(true, outcome))
            assertFalse(CameraCompatibilityPolicy.retainSuccess(false, outcome))
        }
        assertFalse(CameraCompatibilityPolicy.retainSuccess(true, "wrong_lens"))
        assertTrue(CameraCompatibilityPolicy.retainSuccess(false, "verified"))
    }
    @Test fun aResumeSkipsAttemptedRoutesAndAlreadyVerifiedProfiles() {
        val direct = mode.copy(routeCameraId = "wide")
        val pinned = mode.copy(routePhysicalId = "wide")
        val normal = CameraMode(1280, 720, 30)
        val modes = listOf(mode, direct, pinned, normal, mode, mode.copy(fps = 240), mode.copy(width = 7680))
        val pending = CameraCompatibilityPolicy.pending(modes, setOf(direct.variant), setOf(normal.token))
        assertEquals(listOf(mode, pinned), pending)
        assertTrue(CameraCompatibilityPolicy.pending(modes, emptySet(), setOf(mode.token, normal.token)).isEmpty())
    }
    @Test fun retriesAreBoundedByAttemptsTimeAndConsecutiveFailures() {
        assertTrue(CameraCompatibilityPolicy.mayContinue(23, 119_999, 2))
        assertFalse(CameraCompatibilityPolicy.mayContinue(24, 0, 0))
        assertFalse(CameraCompatibilityPolicy.mayContinue(0, 120_000, 0))
        assertFalse(CameraCompatibilityPolicy.mayContinue(0, 0, 3))
    }
    @Test fun ordinaryModesAreCheckedBeforeHighSpeedProbes() {
        val baseline = CameraMode(1280,720,30)
        val uhd30 = CameraMode(3840,2160,30)
        val uhd60 = uhd30.copy(fps=60,minFps=60)
        assertEquals(listOf(baseline,uhd60,uhd30,mode),
            CameraCompatibilityPolicy.pending(listOf(uhd30,uhd60,mode,baseline), emptySet(), emptySet()))
    }
    @Test fun aShortLensCatalogueCannotStartHighSpeedBeforeOtherLensesOrdinaryModes() {
        val baseline = CameraMode(1280,720,30)
        val uhd60 = CameraMode(3840,2160,60)
        val fhd30 = CameraMode(1920,1080,30)
        val queues = listOf(listOf(baseline, uhd60, fhd30, mode).map { "rear" to it },
            listOf(baseline, mode).map { "front" to it })
        val scheduled = CameraCompatibilityPolicy.interleave(queues) { it.second }
        assertEquals(listOf("rear", "front"), scheduled.take(2).map { it.first })
        assertEquals(listOf(baseline,baseline,uhd60,fhd30,mode,mode), scheduled.map { it.second })
        assertTrue(CameraCompatibilityPolicy.interleave(emptyList<List<CameraMode>>()) { it }.isEmpty())
    }
    @Test fun cameraFaultsPauseTheScanButMeasuredMismatchCanAdvance() {
        assertTrue(CameraCompatibilityPolicy.pauseForRecovery("camera_error"))
        assertTrue(CameraCompatibilityPolicy.pauseForRecovery("camera_unavailable"))
        assertFalse(CameraCompatibilityPolicy.pauseForRecovery("wrong_lens"))
        assertFalse(CameraCompatibilityPolicy.pauseForRecovery("unverified"))
        assertFalse(CameraCompatibilityPolicy.pauseForRecovery("verified"))
    }
    @Test fun encoderRateRequiresBothRealTimeAndDistinctTimestamps() {
        val real = CameraCompatibilityRate()
        val sixty = CameraCompatibilityRate()
        val duplicate = CameraCompatibilityRate()
        for (i in 0..240) {
            val now = i * 1000L / 120
            real.frame(now, i * 1_000_000L / 120)
            duplicate.frame(now, i / 2 * 1_000_000L / 60)
            if (i % 2 == 0) sixty.frame(now, i * 1_000_000L / 120)
        }
        assertEquals(120.0, real.fps(), 0.1)
        assertEquals(60.0, sixty.fps(), 0.1)
        assertEquals(60.0, duplicate.fps(), 0.1)
        assertFalse(accepted(sixty.fps()))
        assertFalse(accepted(duplicate.fps()))
    }
    @Test fun aBurstOrSlowDeliveryCannotMasqueradeAsSustained120() {
        val burst = CameraCompatibilityRate()
        val slow = CameraCompatibilityRate()
        for (i in 0..240) {
            burst.frame(10, i * 1_000_000L / 120)
            slow.frame(i * 1000L / 60, i * 1_000_000L / 120)
        }
        assertEquals(0.0, burst.fps(), 0.0)
        assertEquals(60.0, slow.fps(), 0.1)
    }
    @Test fun buffersAreBoundedAndInvalidTimestampsDoNotCount() {
        val rate = CameraCompatibilityRate()
        rate.frame(0, -1)
        for (i in 0..3000) rate.frame(i.toLong(), i * 1000L)
        assertEquals(2000, rate.frames())
    }
}
