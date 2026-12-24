package com.adityavarma.phonecam_link

import io.flutter.plugin.common.StandardMethodCodec
import org.junit.Assert.*
import org.junit.Test

class CameraCommandReplyTest {
    private val state: Map<String, Any> = mapOf(
        "cameraId" to "0|physical=2", "width" to 3840, "fps" to 60,
        "addresses" to mapOf("wifi" to "192.168.1.2", "adb" to "127.0.0.1"),
        "clients" to listOf(mapOf("name" to "PC", "connected" to true)))

    @Test fun localSettingsReplyEncodesNestedAddressesAndAdvancedClientLists() {
        val result=CameraCommandReply.create(state,null)
        val encoded=StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(result)
        encoded.flip()
        val decoded=StandardMethodCodec.INSTANCE.decodeEnvelope(encoded) as Map<*, *>
        assertEquals(state["addresses"], decoded["addresses"])
        assertEquals(state["clients"], decoded["clients"])
        assertEquals(true,decoded["ok"])
    }
    @Test fun rejectedEditStillReturnsEncodableActualConfiguration() {
        val result=CameraCommandReply.create(state,"Unsupported bitrate")
        assertEquals(false,result["ok"])
        assertEquals(60,result["fps"])
        assertEquals("Unsupported bitrate",result["error"])
        assertTrue(StandardMethodCodec.INSTANCE.encodeSuccessEnvelope(result).position()>0)
    }
}
