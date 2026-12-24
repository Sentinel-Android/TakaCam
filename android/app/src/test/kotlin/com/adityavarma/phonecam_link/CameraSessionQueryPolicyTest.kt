package com.adityavarma.phonecam_link
import org.junit.Assert.*
import org.junit.Test
class CameraSessionQueryPolicyTest {
    @Test fun queriesFixedRatesWhenSessionParameterSupported() {
        val ranges=CameraSessionQueryPolicy.candidates(listOf(CameraModeDiscovery.FpsRange(30,30)),true)
        assertEquals(listOf(24,30,60,120),ranges.map { it.upper })
        assertTrue(ranges.all { it.lower==it.upper })
    }
    @Test fun cannotInventRatesWithoutSessionParameters() {
        val defaults=listOf(CameraModeDiscovery.FpsRange(15,30))
        assertEquals(defaults,CameraSessionQueryPolicy.candidates(defaults,false))
    }

    @Test fun openedQueryCannotInventUhd120FromAnAe60Table() {
        val result=CameraSessionQueryPolicy.openedCandidates(listOf(CameraModeDiscovery.FpsRange(30,30),
            CameraModeDiscovery.FpsRange(60,60)),true,true,CameraMode(3840,2160,30))
        assertEquals(listOf(CameraModeDiscovery.FpsRange(60,60)),result)
    }
    @Test fun geometryOnlyQueryMustNotPromoteAnyFrameRate() {
        assertTrue(CameraSessionQueryPolicy.openedCandidates(listOf(CameraModeDiscovery.FpsRange(60,60)),false,true,
            CameraMode(3840,2160,30)).isEmpty())
    }

    @Test fun legacyQueryIgnoringFpsCannotInventUhd60EvenWhenFpsIsASessionKey() {
        assertTrue(CameraSessionQueryPolicy.openedCandidates(listOf(CameraModeDiscovery.FpsRange(60,60)),true,false,
            CameraMode(3840,2160,30)).isEmpty())
    }
}
