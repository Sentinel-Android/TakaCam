package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraLogicalHighSpeedRouteTest {
    private val main=CameraLensIdentity.Signature(listOf(4f),8f,6f,4000,3000,1)
    private val wide=main.copy(focalLengths=listOf(2f))
    private val tele=main.copy(focalLengths=listOf(12f))
    private val members=mapOf("native" to main,"wide" to wide,"tele" to tele)
    private val advertised=listOf(CameraMode(1280,720,120,true),CameraMode(1920,1080,120,true))
    private fun routes(id: String="wide",modes: List<CameraMode> = advertised)=
        CameraLogicalHighSpeedRoute.candidates("logical",id,main,members,0.5f,8f,modes)

    @Test fun derivesZoomFromDiscoveredOpticsAndRetainsPhysicalIdentityRequirement() {
        val result=routes()
        assertEquals(2,result.size)
        assertTrue(result.all { it.routeCameraId=="logical" && it.routePhysicalId==null &&
            it.expectedPhysicalId=="wide" && it.routeZoomRatio==0.5f && it.runtimeProbe })
    }
    @Test fun derivesTeleRoutingWithoutCameraIdOrZoomConstants() {
        assertTrue(routes("tele").all { it.routeZoomRatio==3f && it.expectedPhysicalId=="tele" })
    }
    @Test fun nativeLogicalMemberKeepsItsExistingUnzoomedRoute() { assertTrue(routes("native").isEmpty()) }
    @Test fun cannotInventUhd120FromHdAndFhdMetadata() {
        assertFalse(routes().any { it.width==3840 })
        assertTrue(routes(modes=advertised+CameraMode(3840,2160,120,true)).any { it.width==3840 })
    }
    @Test fun regularModesAndOutOfProtocolRatesAreNotPromoted() {
        assertTrue(routes(modes=listOf(CameraMode(3840,2160,60),CameraMode(1920,1080,240,true))).isEmpty())
    }
    @Test fun routeHintIsBoundedByTheDiscoveredRequestRange() {
        val result=CameraLogicalHighSpeedRoute.candidates("logical","wide",main,members,0.6f,8f,advertised)
        assertTrue(result.all { it.routeZoomRatio==0.6f && it.expectedPhysicalId=="wide" })
        assertTrue(CameraLogicalHighSpeedRoute.candidates("logical","wide",main,members,1f,8f,advertised).isEmpty())
    }
    @Test fun uniquelyWidestLensUsesActualBoundaryRatherThanApproximateFov() {
        val wideGeometry=wide.copy(focalLengths=listOf(2.4f))
        val result=CameraLogicalHighSpeedRoute.candidates("logical","wide",main,
            members+mapOf("wide" to wideGeometry),0.5f,8f,advertised)
        assertTrue(result.isNotEmpty())
        assertTrue(result.all { it.routeZoomRatio==0.5f && it.primePhysicalLens })
    }
    @Test fun intermediateWideLensRetainsItsGeometryHint() {
        val extra=wide.copy(focalLengths=listOf(1f))
        val result=CameraLogicalHighSpeedRoute.candidates("logical","wide",main,
            members+mapOf("wider" to extra),0.25f,8f,advertised)
        assertTrue(result.isNotEmpty())
        assertTrue(result.all { it.routeZoomRatio==0.5f })
    }
    @Test fun primedAttemptDoesNotInheritEarlierUnprimedFailure() {
        val route=routes().first()
        assertTrue(route.primePhysicalLens)
        assertNotEquals(route.variant,route.copy(primePhysicalLens=false).variant)
    }
    @Test fun invalidOrIncompleteGeometryFailsClosed() {
        assertTrue(CameraLogicalHighSpeedRoute.candidates("logical","wide",null,members,0.5f,8f,advertised).isEmpty())
        assertTrue(CameraLogicalHighSpeedRoute.candidates("logical","missing",main,members,0.5f,8f,advertised).isEmpty())
        assertTrue(CameraLogicalHighSpeedRoute.candidates("logical","wide",main,members+mapOf("unknown" to null),0.5f,8f,advertised).isEmpty())
        assertTrue(CameraLogicalHighSpeedRoute.candidates("logical","wide",main,members+mapOf("other" to main),0.5f,8f,advertised).isEmpty())
        assertTrue(CameraLogicalHighSpeedRoute.candidates("logical","wide",main,members,Float.NaN,8f,advertised).isEmpty())
    }
    @Test fun variantIncludesHintAndCannotReuseAnotherRoutesFailure() {
        val route=routes().first()
        assertNotEquals(route.variant,route.copy(routeZoomRatio=null).variant)
        assertNotEquals(route.variant,route.copy(routeZoomRatio=0.6f).variant)
    }
    @Test fun existingWorkingRoutesHavePriorityBeforeNewProbes() {
        val direct=advertised.last().copy(routeCameraId="wide-direct")
        val pinned=direct.copy(routeCameraId="logical",routePhysicalId="wide")
        val probe=routes().last()
        assertEquals(direct,CameraModePolicy.select(listOf(probe,pinned,direct),1920,1080,120))
        assertEquals(pinned,CameraModePolicy.select(listOf(probe,pinned),1920,1080,120))
        assertEquals(probe,CameraModePolicy.select(listOf(probe),1920,1080,120))
    }
    @Test fun failed120StillKeepsLensAndResolutionBeforeDowngradingFps() {
        val available=listOf(CameraMode(1920,1080,60),CameraMode(1280,720,120,true))
        assertEquals("1920x1080@60",CameraModePolicy.select(available,1920,1080,120)?.token)
    }
}
