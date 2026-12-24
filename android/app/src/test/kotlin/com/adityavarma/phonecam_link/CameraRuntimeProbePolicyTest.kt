package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraRuntimeProbePolicyTest {
    private val uhd30 = CameraMode(3840, 2160, 30)
    private val sixty = CameraModeDiscovery.FpsRange(60, 60)
    private fun probes(ranges: List<CameraModeDiscovery.FpsRange> = listOf(sixty),
                       modes: List<CameraMode> = listOf(uhd30)) =
        CameraRuntimeProbePolicy.candidates(3840, 2160, ranges, modes)

    @Test fun conservativeUhd30GetsAdvertised60Trial() {
        val trial = probes().single()
        assertEquals(60, trial.fps); assertTrue(trial.runtimeProbe); assertFalse(trial.highSpeed)
        assertEquals(60, trial.minFps)
        assertEquals(true, trial.asMap()["runtimeProbe"])
    }
    @Test fun global60DoesNotInventUhd120() {
        assertFalse(probes().any { it.fps == 120 })
    }
    @Test fun noHigherAdvertisedRangeMeansNoTrial() {
        assertTrue(probes(listOf(CameraModeDiscovery.FpsRange(15, 30))).isEmpty())
        assertTrue(probes(modes = listOf(uhd30.copy(fps = 60))).isEmpty())
    }
    @Test fun requiresEstablishedNormalModeAtSameSize() {
        assertTrue(probes(modes = emptyList()).isEmpty())
        assertTrue(probes(modes = listOf(CameraMode(1920, 1080, 30))).isEmpty())
        assertTrue(probes(modes = listOf(uhd30.copy(highSpeed = true))).isEmpty())
    }
    @Test fun workingHdAndFhdRecipesAreUnchanged() {
        for ((width, height) in listOf(1280 to 720, 1920 to 1080)) {
            val modes = listOf(CameraMode(width, height, 60), CameraMode(width, height, 120, true))
            assertTrue(CameraRuntimeProbePolicy.candidates(width, height, listOf(sixty), modes).isEmpty())
        }
    }
    @Test fun excludesUnsupportedResolutions() {
        assertTrue(CameraRuntimeProbePolicy.candidates(2560, 1440, listOf(sixty),
            listOf(CameraMode(2560, 1440, 30))).isEmpty())
    }
    @Test fun rejectsMalformedOrUnexposedFpsRanges() {
        assertTrue(probes(listOf(CameraModeDiscovery.FpsRange(0, 60),
            CameraModeDiscovery.FpsRange(120, 60), CameraModeDiscovery.FpsRange(90, 90),
            CameraModeDiscovery.FpsRange(240, 240))).isEmpty())
    }
    @Test fun keepsDistinctFixedAndVariableCaptureRecipes() {
        val trials = probes(listOf(CameraModeDiscovery.FpsRange(15, 60), sixty, sixty))
        assertEquals(listOf(60, 15), trials.map { it.minFps })
        assertEquals(2, trials.map { it.variant }.distinct().size)
        assertEquals(trials.first().variant, trials.first().copy(runtimeProbe = false).variant)
    }
    @Test fun failedUhd60PreservesResolutionBeforeFps() {
        val availability = CameraModeAvailability(); val trial = probes().single()
        availability.reject("main", trial)
        val remaining = availability.available("main", listOf(uhd30, trial, CameraMode(1920, 1080, 60)))
        assertEquals(uhd30, CameraModePolicy.select(remaining, 3840, 2160, 60))
    }
    @Test fun routeFailureDoesNotRemoveVerifiedAlternativeOrAnotherLens() {
        val availability = CameraModeAvailability()
        val pinned = probes().single().copy(routeCameraId = "logical", routePhysicalId = "main")
        val logical = pinned.copy(routePhysicalId = null, expectedPhysicalId = "main")
        availability.verify("main", logical); availability.reject("main", pinned)
        assertEquals(listOf(logical), availability.available("main", listOf(pinned, logical)))
        assertEquals(listOf(pinned), availability.available("ultraWide", listOf(pinned)))
    }
}
