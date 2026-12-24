package com.adityavarma.phonecam_link
import org.junit.Assert.*
import org.junit.Test
class CameraDiagnosticHistoryTest {
    @Test fun fullLensMatrixKeepsMoreThan96Events() {
        val h=CameraDiagnosticHistory()
        repeat(1000) { h.add(mapOf("event" to "attempt","index" to it)) }
        assertEquals(1000,(h.snapshot()["attempts"] as List<*>).size)
        assertEquals(false,h.snapshot()["historyTruncated"])
    }
    @Test fun overflowIsReportedAndEarlierModeResultSurvives() {
        val h=CameraDiagnosticHistory(3)
        val mode=CameraMode(1920,1080,120,true).asMap()
        h.add(mapOf("event" to "ready","experience" to "Standard","mode" to mode,"verifiedEncoderFps" to 119.7))
        repeat(5) { h.add(mapOf("event" to "attempt")) }
        assertEquals(3L,h.dropped)
        assertEquals(true,h.snapshot()["historyTruncated"])
        val summary=(h.snapshot()["modeResults"] as List<*>).single() as Map<*,*>
        assertEquals(119.7,summary["verifiedEncoderFps"])
    }
    @Test fun frontAndRearResultsNeverOverwriteEachOther() {
        val h=CameraDiagnosticHistory()
        for(id in listOf("front","rear")) h.add(mapOf("event" to "ready","experience" to "Standard",
            "mode" to CameraMode(1920,1080,120,true,routeCameraId=id).asMap()))
        assertEquals(2,(h.snapshot()["modeResults"] as List<*>).size)
    }
}
