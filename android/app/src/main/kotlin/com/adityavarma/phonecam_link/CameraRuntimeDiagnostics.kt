package com.adityavarma.phonecam_link

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Only configuration events are journaled; capture timing stays in memory. */
object CameraRuntimeDiagnostics {
    private val history=CameraDiagnosticHistory()
    private val active=mutableMapOf<String,Map<String,Any?>>()
    private val writer=java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task,"PhoneCam-Diagnostics").apply { isDaemon=true }
    }
    private var journal: java.io.File?=null
    private var archive: java.io.File?=null
    private var journalError: String?=null
    @Synchronized fun initialize(context: Context) {
        if(journal!=null) return
        val dir=context.filesDir
        val current=java.io.File(dir,"camera-diagnostics.jsonl")
        val previous=java.io.File(dir,"camera-diagnostics.previous.jsonl")
        runCatching {
            for(file in listOf(previous,current)) if(file.isFile) file.useLines { lines ->
                lines.forEach { line -> runCatching { history.add(decode(JSONObject(line))) } }
            }
        }.onFailure { journalError=it.toString() }
        archive=previous;journal=current
    }
    @Synchronized fun record(experience: String,event: String,fields: Map<String,Any?> = emptyMap()) {
        val entry=mapOf("experience" to experience,"event" to event,
            "elapsedMs" to android.os.SystemClock.elapsedRealtime(),
            "wallTimeMs" to System.currentTimeMillis())+fields
        history.add(entry)
        val file=journal ?: return
        val previous=archive ?: return
        val line=JSONObject(entry).toString()+"\n"
        writer.execute {
            runCatching {
                // Two bounded journals preserve recent attempts across app restarts.
                if(file.length()>4L*1024*1024) {
                    file.copyTo(previous,overwrite=true)
                    file.writeText("")
                }
                file.appendText(line)
            }.onFailure { synchronized(this) { journalError=it.toString() } }
        }
    }
    @Synchronized fun update(experience: String,fields: Map<String,Any?>) {
        active[experience]=active[experience].orEmpty()+fields
    }
    @Synchronized fun measurements(experience: String): Map<String,Any?> =
        active[experience].orEmpty().filterKeys { it in setOf("verifiedEncoderFps","rejectedEncoderFps",
            "sensorFps","sensorFrameDurationNs","expectedPhysicalId","actualPhysicalId","timingSource",
            "measuredEncoderFps","encodedRateStatus","routeIdentityVerified","captureStartedCount",
            "captureResultCount","captureFailureCount","encodedFrameCount",
            "opticallyMatchedPhysicalId","verifiedPhysicalId","lensVerificationMethod",
            "opticalStableSamples","focalLengthMm","aperture","requestedBitrateBps","encodedBitrateBps",
            "encodedBitrateWindowMs","encoderOutputWidth","encoderOutputHeight","encoderOutputBitrateBps") }
    @Synchronized fun snapshot(): Map<String,Any> = history.snapshot()+mapOf(
        "formatVersion" to 4,"active" to active.toMap(),"journalAvailable" to (journal!=null),
        "journalError" to journalError.orEmpty())
    private fun decode(json: JSONObject): Map<String,Any?> = json.keys().asSequence().associateWith { key ->
        fun value(item: Any?): Any? = when(item) {
            JSONObject.NULL -> null
            is JSONObject -> decode(item)
            is JSONArray -> (0 until item.length()).map { value(item.get(it)) }
            else -> item
        }
        value(json.get(key))
    }
}
