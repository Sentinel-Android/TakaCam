package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraVendorCapabilitiesTest {
    @Test fun typedSamsungTablePreservesTheAdvertisedUhdEntryWithoutInventingARoute() {
        val rows = CameraVendorCapabilities.decodeSamsung("sensor", intArrayOf(
            3840,2160,120,120,0, 1920,1080,120,120,0, 1920,1080,240,240,0,
            1920,824,120,120,0, 1280,720,120,120,0, 1280,720,240,240,0))
        assertEquals(6, rows.size)
        val uhd = rows.first()
        assertEquals("sensor", uhd.sensorId)
        assertEquals(3840, uhd.width)
        assertEquals(120, uhd.maxFps)
        assertEquals("capture_adapter_required", uhd.asMap(false)["status"])
        assertEquals("advertised_route_requires_capture_check", uhd.asMap(true)["status"])
    }
    @Test fun malformedOrUnknownLayoutsAreNotGuessed() {
        for (invalid in listOf(null, intArrayOf(), intArrayOf(3840,2160,120,120),
            intArrayOf(0,2160,120,120,0), intArrayOf(3840,2160,240,120,0),
            intArrayOf(3840,2160,0,120,0), intArrayOf(3840,2160,120,1001,0), IntArray(1025))) {
            assertTrue(CameraVendorCapabilities.decodeSamsung("sensor", invalid).isEmpty())
        }
    }
    @Test fun unknownFifthFieldIsNotAssumedToBeAnAndroidBatchSize() {
        val rows = CameraVendorCapabilities.decodeSamsung("sensor", intArrayOf(3840,2160,120,120,-7))
        assertEquals(1, rows.size)
        assertFalse(rows.first().asMap(false).containsKey("batchSize"))
    }
}
