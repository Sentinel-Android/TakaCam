package com.adityavarma.phonecam_link

/** Preserve native nested maps/lists so StandardMessageCodec can encode replies. */
object CameraCommandReply {
    fun create(state: Map<String, Any>, error: String?): Map<String, Any> =
        state + mapOf("ok" to (error == null)) +
            if (error == null) emptyMap() else mapOf("error" to error)
}
