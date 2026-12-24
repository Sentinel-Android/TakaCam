package com.adityavarma.phonecam_link

import org.junit.Assert.*
import org.junit.Test

class CameraOpticalIdentityTest {
    private val main=CameraOpticalIdentity.Lens(listOf(4.2f),listOf(1.8f))
    private val tele=CameraOpticalIdentity.Lens(listOf(9.1f),listOf(2.4f))
    private val lenses=mapOf("sensor-a" to main,"sensor-b" to tele)
    private fun verifier()=CameraOpticalIdentity.Verifier("sensor-a",lenses,true)
    @Test fun liveOpticsIdentifyADiscoveredPhysicalIdWithoutZoomLabels() {
        assertEquals("sensor-a",CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,lenses))
        assertEquals("sensor-b",CameraOpticalIdentity.uniqueMatch(9.1f,2.4f,lenses))
    }
    @Test fun apertureDisambiguatesEqualFocalLengths() {
        val map=mapOf("a" to main,"b" to main.copy(apertures=listOf(2.8f)))
        assertEquals("a",CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,map))
        assertEquals("b",CameraOpticalIdentity.uniqueMatch(4.2f,2.8f,map))
    }
    @Test fun indistinguishableSensorsNeverProduceAnIdentity() {
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,mapOf("a" to main,"b" to main)))
    }
    @Test fun unknownPhysicalMemberCannotBeSilentlyIgnored() {
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,lenses+mapOf("unknown" to null)))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,lenses+mapOf("unknown" to main.copy(focalLengthsMm=emptyList()))))
    }
    @Test fun incompleteApertureAtTheSameFocalLengthPreventsFalseUniqueness() {
        val unknown=main.copy(apertures=emptyList())
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,mapOf("a" to main,"b" to unknown)))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,mapOf("a" to unknown)))
    }
    @Test fun missingUnrelatedApertureCannotCreateAnAmbiguousFocalMatch() {
        assertEquals("sensor-a",CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,
            lenses+mapOf("other" to tele.copy(apertures=emptyList()))))
    }
    @Test fun missingInvalidOrUnsupportedLiveOpticsFailClosed() {
        assertNull(CameraOpticalIdentity.uniqueMatch(null,1.8f,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,null,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(Float.NaN,1.8f,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,Float.POSITIVE_INFINITY,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(-4.2f,1.8f,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,0f,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,2.4f,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.2f,1.8f,emptyMap()))
    }
    @Test fun numericalRoundingDoesNotBecomeABroadFocalTolerance() {
        assertEquals("sensor-a",CameraOpticalIdentity.uniqueMatch(4.2001f,1.8001f,lenses))
        assertNull(CameraOpticalIdentity.uniqueMatch(4.3f,1.8f,lenses))
    }
    @Test fun batchOfResultsAloneCannotCommitBeforeTheStabilityWindow() {
        val v=verifier()
        assertFalse(v.observe(null,4.2f,1.8f,0).verified)
        assertFalse(v.observe(null,4.2f,1.8f,0).verified)
        assertFalse(v.observe(null,4.2f,1.8f,0).verified)
        assertFalse(v.observe(null,4.2f,1.8f,99).verified)
        val result=v.observe(null,4.2f,1.8f,100)
        assertTrue(result.verified);assertFalse(result.mismatch)
        assertEquals("sensor-a",result.matchedPhysicalId)
        assertEquals("unique live optical match",result.method)
    }
    @Test fun oneObservationCannotVerifyDespiteElapsedTime() {
        assertFalse(verifier().observe(null,4.2f,1.8f,5000).verified)
    }
    @Test fun reportedIdRemainsAuthoritativeOverMatchingOptics() {
        val v=verifier()
        val wrong=v.observe("sensor-b",4.2f,1.8f,0)
        assertTrue(wrong.mismatch);assertFalse(wrong.verified)
        assertEquals("reported physical ID",wrong.method)
        val correct=v.observe("sensor-a",null,null,1)
        assertTrue(correct.verified);assertFalse(correct.mismatch)
    }
    @Test fun otherLensOpticsAreRejectedWithoutSubstitutingThatLens() {
        val result=verifier().observe(null,9.1f,2.4f,0)
        assertFalse(result.verified);assertTrue(result.mismatch)
        assertEquals("sensor-b",result.matchedPhysicalId)
    }
    @Test fun missingEvidenceResetsTheOpticalStabilityWindow() {
        val v=verifier()
        v.observe(null,4.2f,1.8f,0);v.observe(null,4.2f,1.8f,50)
        assertFalse(v.observe(null,null,null,100).verified)
        assertFalse(v.observe(null,4.2f,1.8f,150).verified)
        assertFalse(v.observe(null,4.2f,1.8f,200).verified)
        assertTrue(v.observe(null,4.2f,1.8f,250).verified)
    }
    @Test fun ambiguousOpticsNeverBecomeVerifiedMerelyByWaiting() {
        val v=CameraOpticalIdentity.Verifier("a",mapOf("a" to main,"b" to main),true)
        repeat(100) { assertFalse(v.observe(null,4.2f,1.8f,it*100L).verified) }
    }
    @Test fun opticalFallbackMustBeExplicitlyEligibleForTheSelectedRoute() {
        val v=CameraOpticalIdentity.Verifier("sensor-a",lenses,false)
        repeat(10) { assertFalse(v.observe(null,4.2f,1.8f,it*100L).verified) }
        assertTrue(v.observe("sensor-a",null,null,1001).verified)
    }
    @Test fun directFront120DoesNotAcquireAnUnnecessaryLogicalIdentityGate() {
        val v=CameraOpticalIdentity.Verifier(null,emptyMap(),false)
        assertTrue(v.observe(null,null,null,0).verified)
    }
    @Test fun previouslyVerifiedOpticsDoNotMaskASubsequentLensChange() {
        val v=verifier()
        v.observe(null,4.2f,1.8f,0);v.observe(null,4.2f,1.8f,50)
        assertTrue(v.observe(null,4.2f,1.8f,100).verified)
        assertFalse(v.observe(null,null,null,150).verified)
        assertTrue(v.observe(null,9.1f,2.4f,200).mismatch)
    }
    @Test fun newZoomRouteMaySettleButWrongLensNeverBecomesVerified() {
        val v=CameraOpticalIdentity.Verifier("sensor-b",lenses,true,500)
        assertFalse(v.observe("sensor-a",null,null,1000).verified)
        assertFalse(v.observe("sensor-a",null,null,1499).mismatch)
        val wrong=v.observe("sensor-a",null,null,1500)
        assertTrue(wrong.mismatch);assertFalse(wrong.verified)
    }
    @Test fun correctLensCanArriveWithinSettlingWindow() {
        val v=CameraOpticalIdentity.Verifier("sensor-b",lenses,true,500)
        v.observe("sensor-a",null,null,0)
        assertTrue(v.observe("sensor-b",null,null,100).verified)
        assertTrue(v.observe("sensor-a",null,null,101).mismatch)
    }
    @Test fun opticalSettlingStillRequiresStableUniqueTargetEvidence() {
        val v=CameraOpticalIdentity.Verifier("sensor-b",lenses,true,500)
        assertFalse(v.observe(null,4.2f,1.8f,0).mismatch)
        assertFalse(v.observe(null,9.1f,2.4f,10).verified)
        assertFalse(v.observe(null,9.1f,2.4f,60).verified)
        assertTrue(v.observe(null,9.1f,2.4f,110).verified)
        assertTrue(v.observe(null,4.2f,1.8f,111).mismatch)
    }
}
