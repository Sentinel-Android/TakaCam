package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraModeDiscoveryTest {
    private fun range(a: Int, b: Int) = CameraModeDiscovery.FpsRange(a,b)
    @Test fun physicalDurationCapsLogicalFpsClaims() {
        val modes=CameraModeDiscovery.modes(3840,2160,16_666_666L,listOf(range(30,60),range(120,120)),emptyList())
        assertEquals(listOf(60),modes.map { it.fps })
    }
    @Test fun unknownDurationDoesNotMeanUnlimitedRegularFps() {
        assertTrue(CameraModeDiscovery.modes(3840,2160,0L,listOf(range(30,120)),emptyList()).isEmpty())
    }
    @Test fun highSpeedPreviewRangeDoesNotInvent120() {
        val modes=CameraModeDiscovery.modes(1920,1080,0L,emptyList(),listOf(range(30,240),range(240,240)))
        assertEquals(listOf(240),modes.map { it.fps }.distinct())
        assertFalse(modes.any { it.fps == 120 })
        assertTrue(modes.all { it.highSpeed })
    }
    @Test fun regular120DoesNotRequireConstrainedHighSpeedSession() {
        assertFalse(CameraModeDiscovery.modes(1920,1080,8_333_333L,listOf(range(120,120)),emptyList()).single().highSpeed)
    }
    @Test fun fixedRangePreferredOverVariableRangeWithSameMaximum() {
        val modes=CameraModeDiscovery.modes(1280,720,16_666_666L,listOf(range(15,60),range(60,60)),emptyList())
        assertEquals(60,modes.first().minFps)
        assertEquals(2,modes.size)
        assertEquals(15,modes.last().minFps)
    }
    @Test fun regularAndConstrainedVariantsAreRetainedForRuntimeFallback() {
        val modes=CameraModeDiscovery.modes(1920,1080,8_333_333L,
            listOf(range(120,120)),listOf(range(120,120)))
        assertEquals(2,modes.size)
        assertEquals(1,modes.map { it.token }.distinct().size)
        assertEquals(2,modes.map { it.variant }.distinct().size)
        assertFalse(modes.first().highSpeed)
        assertTrue(modes.last().highSpeed)
    }
    @Test fun eachSizeHasItsOwnFpsBudget() {
        val ranges=listOf(range(30,30),range(60,60))
        assertEquals(listOf(30),CameraModeDiscovery.modes(3840,2160,33_333_333L,ranges,emptyList()).map{it.fps})
        assertEquals(listOf(30,60),CameraModeDiscovery.modes(1920,1080,16_666_666L,ranges,emptyList()).map{it.fps})
    }
    @Test fun variableSingleEncoderHighSpeedRangeExposes120() {
        val modes=CameraModeDiscovery.modes(3840,2160,0L,emptyList(),listOf(range(30,120)))
        assertEquals(120,modes.single().fps)
        assertEquals(30,modes.single().minFps)
        assertTrue(modes.single().highSpeed)
    }
    @Test fun highSpeedPrefersFixedRangeButRetainsVariableVariant() {
        val modes=CameraModeDiscovery.modes(1920,1080,0L,emptyList(),listOf(range(30,120),range(120,120)))
        assertEquals(listOf(120,30), modes.map { it.minFps })
    }
    @Test fun directAndPhysicalRoutesStayDistinctForSameSensor() {
        val mode=CameraMode(3840,2160,120,true)
        assertNotEquals(mode.copy(routeCameraId="3").variant,
            mode.copy(routeCameraId="0",routePhysicalId="3").variant)
    }
}
