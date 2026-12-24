package com.adityavarma.phonecam_link

import kotlin.math.abs

/** Runtime optical evidence maps to discovered physical IDs; it never assumes a zoom ratio. */
object CameraOpticalIdentity {
    data class Lens(val focalLengthsMm: List<Float>,val apertures: List<Float>)
    private fun valid(values: List<Float>)=values.isNotEmpty() && values.all { it.isFinite() && it>0f }
    private fun near(a: Float,b: Float)=abs(a-b)<=0.001f+0.0001f*maxOf(abs(a),abs(b))

    fun uniqueMatch(focalMm: Float?,aperture: Float?,lenses: Map<String,Lens?>): String? {
        if(focalMm==null || aperture==null || !focalMm.isFinite() || !aperture.isFinite() ||
            focalMm<=0 || aperture<=0 || lenses.isEmpty()) return null
        // An unknown physical sensor could be an indistinguishable match; never exclude it silently.
        if(lenses.values.any { it==null || !valid(it.focalLengthsMm) }) return null
        val possible=lenses.filterValues { lens -> lens!=null &&
            lens.focalLengthsMm.any { near(it,focalMm) } &&
            (!valid(lens.apertures) || lens.apertures.any { near(it,aperture) }) }
        val match=possible.entries.singleOrNull() ?: return null
        return match.key.takeIf { valid(match.value!!.apertures) }
    }

    data class Evidence(val verified: Boolean,val mismatch: Boolean,val matchedPhysicalId: String?,
        val method: String,val stableSamples: Int)

    class Verifier(private val expected: String?,private val lenses: Map<String,Lens?>,
        private val allowOptical: Boolean, initialSettlingMs: Long = 0) {
        private val settlingMs=initialSettlingMs.coerceIn(0,1000)
        private var firstObservationMs: Long?=null
        private var everVerified=false
        private var candidate: String?=null
        private var stableSamples=0
        private var sinceMs=0L
        fun observe(reportedId: String?,focalMm: Float?,aperture: Float?,nowMs: Long): Evidence {
            if(firstObservationMs==null) firstObservationMs=nowMs
            val result=observeCurrent(reportedId,focalMm,aperture,nowMs)
            if(result.verified) everVerified=true
            // A new optical routing request may initially return the old lens.
            // It remains unverified/unpublished throughout this bounded grace.
            return if(result.mismatch && !everVerified && nowMs-firstObservationMs!!<settlingMs)
                result.copy(mismatch=false,method="waiting for requested physical lens (${result.method})")
                else result
        }
        private fun observeCurrent(reportedId: String?,focalMm: Float?,aperture: Float?,nowMs: Long): Evidence {
            if(expected==null) return Evidence(true,false,null,"explicit capture route",0)
            if(reportedId!=null) {
                reset()
                return Evidence(reportedId==expected,reportedId!=expected,reportedId,"reported physical ID",0)
            }
            val matched=if(allowOptical) uniqueMatch(focalMm,aperture,lenses) else null
            if(matched==null) {
                reset()
                return Evidence(false,false,null,"physical identity unavailable",0)
            }
            if(matched!=expected) {
                reset()
                return Evidence(false,true,matched,"unique live optical match",0)
            }
            if(candidate!=matched) { candidate=matched;stableSamples=0;sinceMs=nowMs }
            stableSamples=(stableSamples+1).coerceAtMost(3)
            // Batched high-speed results can arrive together. Require time as well as samples.
            return Evidence(stableSamples>=3 && nowMs-sinceMs>=100,false,matched,
                "unique live optical match",stableSamples)
        }
        private fun reset() { candidate=null;stableSamples=0;sinceMs=0 }
    }
}
