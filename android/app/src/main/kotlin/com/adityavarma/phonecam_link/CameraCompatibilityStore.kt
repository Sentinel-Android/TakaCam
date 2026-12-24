package com.adityavarma.phonecam_link

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Local, bounded, atomic cache. Saved success changes recipe ranking, never skips live verification. */
object CameraCompatibilityStore {
    private var file: AtomicFile? = null
    private var root = JSONObject()
    private var scope = ""
    private var error: String? = null
    private const val MAX_RECORDS = 256
    private fun hash(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Synchronized fun initialize(context: Context) {
        if (file != null) return
        // Compatibility evidence belongs to this installation, not a cloud/device backup.
        val destination = File(context.noBackupFilesDir, "camera-compatibility.json")
        file = AtomicFile(destination)
        val base = hash("${Build.FINGERPRINT}|${Build.DEVICE}|${Build.VERSION.SDK_INT}|${CameraCompatibilityPolicy.PIPELINE_VERSION}")
        root = runCatching {
            if (destination.length() > 2_000_000) error("Oversized compatibility cache")
            JSONObject(requireNotNull(file).openRead().bufferedReader().use { it.readText() })
        }.getOrDefault(JSONObject())
        if (root.optString("base") != base) root = JSONObject().put("base", base)
        if (root.optJSONObject("profiles") == null) root.put("profiles", JSONObject())
    }

    @Synchronized fun catalog(choices: List<LensChoice>, advertised: List<CameraAdvertisedCapability>) {
        if (file == null || choices.isEmpty()) { scope = ""; return }
        val identity = choices.sortedBy { it.id }.joinToString("\n") { choice ->
            "${choice.id}|${choice.focalLengthsMm}|${choice.opticalScale}|${choice.hardwareSignature}|" +
                choice.discoveredModes.map { it.variant }.sorted().joinToString(",")
        } + advertised.sortedWith(compareBy<CameraAdvertisedCapability> { it.sensorId }
            .thenBy { it.width }.thenBy { it.height }.thenBy { it.maxFps }.thenBy { it.minFps }).joinToString("|") +
            CameraEncoder.diagnostics().sortedBy { it["name"].toString() }.joinToString("|")
        scope = hash(identity)
        val profiles = root.getJSONObject("profiles")
        if (profiles.optJSONObject(scope)?.optJSONObject("records") == null) {
            // A temporary camera-list change must not destroy the preceding working profile.
            if (profiles.length() >= 3) {
                val oldest = profiles.keys().asSequence().minByOrNull {
                    profiles.optJSONObject(it)?.optLong("updatedAt") ?: 0L }
                oldest?.let { profiles.remove(it) }
            }
            profiles.put(scope, JSONObject().put("records", JSONObject()).put("updatedAt", System.currentTimeMillis()))
        }
    }

    private fun records(): JSONObject? = root.optJSONObject("profiles")?.optJSONObject(scope)?.optJSONObject("records")
    @Synchronized fun presented() { root.put("setupPresented", true); save() }
    @Synchronized fun needsSetup() = file != null && !root.optBoolean("setupPresented")
    @Synchronized fun preferred(lens: String, mode: CameraMode, plan: CameraEncoder.Plan): Boolean =
        records()?.optJSONObject(CameraCompatibilityPolicy.key(lens, mode, plan.name, plan.bitrate, plan.bitrateMode))
            ?.optBoolean("verified") == true

    @Synchronized fun attempted(lens: String, mode: CameraMode, plan: CameraEncoder.Plan): Boolean =
        records()?.has(CameraCompatibilityPolicy.key(lens, mode, plan.name, plan.bitrate, plan.bitrateMode)) == true

    @Synchronized fun record(lens: String, mode: CameraMode, plan: CameraEncoder.Plan, status: String,
        measuredFps: Double?, reason: String?, source: String, captureScope: String = scope) {
        if (captureScope.isEmpty() || captureScope != scope) return
        val records = records() ?: return
        val key = CameraCompatibilityPolicy.key(lens, mode, plan.name, plan.bitrate, plan.bitrateMode)
        val previous = records.optJSONObject(key)
        // Busy/thermal/low-light/session errors remain retryable and do not erase earlier success.
        val verified = CameraCompatibilityPolicy.retainSuccess(previous?.optBoolean("verified") == true, status)
        if (!records.has(key) && records.length() >= MAX_RECORDS) {
            val oldest = records.keys().asSequence().minByOrNull { records.getJSONObject(it).optLong("attemptedAt") }
            oldest?.let { records.remove(it) }
        }
        val item = JSONObject().put("lensId", lens).put("mode", JSONObject(mode.asMap()))
            .put("encoder", plan.name).put("bitrate", plan.bitrate).put("bitrateMode", plan.bitrateMode)
            .put("verified", verified).put("lastOutcome", status).put("attemptedAt", System.currentTimeMillis())
            .put("source", source).put("reason", reason?.take(600))
        if (measuredFps != null && measuredFps.isFinite()) item.put("measuredEncoderFps", measuredFps)
        if (verified) item.put("verifiedAt", if (status == "verified") System.currentTimeMillis() else previous?.optLong("verifiedAt"))
        records.put(key, item)
        root.getJSONObject("profiles").getJSONObject(scope).put("updatedAt", System.currentTimeMillis())
        save()
    }

    @Synchronized fun scope() = scope
    @Synchronized fun snapshot(): Map<String, Any?> {
        val rows = records()?.let { r -> r.keys().asSequence().map { r.getJSONObject(it) }.toList() }.orEmpty()
        return mapOf("formatVersion" to 1, "pipelineVersion" to CameraCompatibilityPolicy.PIPELINE_VERSION,
            "scope" to scope, "setupPresented" to root.optBoolean("setupPresented"),
            "verifiedRecipes" to rows.count { it.optBoolean("verified") }, "checkedRecipes" to rows.size,
            "liveVerificationRequired" to true, "error" to error, "records" to JSONArray(rows))
    }

    private fun save() {
        val target = file ?: return
        var stream: java.io.FileOutputStream? = null
        try {
            stream = target.startWrite(); stream.write(root.toString().toByteArray()); target.finishWrite(stream)
            error = null
        } catch (failure: Exception) {
            stream?.let { target.failWrite(it) }
            error = "${failure.javaClass.simpleName}: ${failure.message}"
        }
    }
}
