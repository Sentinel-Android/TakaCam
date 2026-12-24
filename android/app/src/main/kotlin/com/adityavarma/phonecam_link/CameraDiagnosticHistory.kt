package com.adityavarma.phonecam_link

/** Bounded event history plus independent last results for each mode/route. */
class CameraDiagnosticHistory(private val capacity: Int=2048,private val summaryCapacity: Int=512) {
    init { require(capacity>0 && summaryCapacity>0) }
    private val events=java.util.ArrayDeque<Map<String,Any?>>()
    private val results=linkedMapOf<String,Map<String,Any?>>()
    var dropped=0L
        private set
    fun add(event: Map<String,Any?>) {
        if(events.size>=capacity) { events.removeFirst();dropped++ }
        events.addLast(event.toMap())
        val mode=event["mode"] as? Map<*,*> ?: return
        if(event["event"] !in listOf("ready","rejected")) return
        val key=listOf(event["experience"],mode["routeCameraId"],mode["routePhysicalId"],
            mode["expectedPhysicalId"],mode["width"],mode["height"],mode["fps"],mode["minFps"],mode["highSpeed"]).joinToString("/")
        results.remove(key)
        results[key]=event.toMap()
        if(results.size>summaryCapacity) results.remove(results.keys.first())
    }
    fun snapshot(): Map<String,Any> = mapOf("attempts" to events.toList(),"modeResults" to results.values.toList(),
        "historyCapacity" to capacity,"historyTruncated" to (dropped>0),"droppedEvents" to dropped)
}
