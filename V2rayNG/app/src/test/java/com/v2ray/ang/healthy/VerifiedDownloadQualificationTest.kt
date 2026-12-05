package com.v2ray.ang.healthy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VerifiedDownloadQualificationTest {

    @Test
    fun acceptsSamplesAtMinimumAverageSpeed() {
        val result = VerifiedDownloadQualification.evaluate(5.0, 5.0)

        val accepted = requireNotNull(result)
        assertEquals(5.0, accepted.averageSpeedMbps, 0.000001)
        assertEquals(1.0, accepted.stability, 0.000001)
    }

    @Test
    fun acceptsExactStabilityBoundary() {
        val result = VerifiedDownloadQualification.evaluate(7.0, 10.0)

        val accepted = requireNotNull(result)
        assertEquals(8.5, accepted.averageSpeedMbps, 0.000001)
        assertEquals(0.70, accepted.stability, 0.000001)
    }

    @Test
    fun rejectsAverageSpeedBelowMinimum() {
        assertNull(VerifiedDownloadQualification.evaluate(4.9, 4.9))
    }

    @Test
    fun rejectsStabilityBelowMinimumEvenWhenAverageSpeedPasses() {
        assertNull(VerifiedDownloadQualification.evaluate(3.0, 7.0))
    }

    @Test
    fun rejectsMissingOrInvalidSamples() {
        assertNull(VerifiedDownloadQualification.evaluate(0.0, 10.0))
        assertNull(VerifiedDownloadQualification.evaluate(-1.0, 10.0))
        assertNull(VerifiedDownloadQualification.evaluate(Double.NaN, 10.0))
        assertNull(VerifiedDownloadQualification.evaluate(Double.POSITIVE_INFINITY, 10.0))
    }

    @Test
    fun rejectsNonFiniteQualificationMetrics() {
        assertFalse(VerifiedDownloadQualification.isQualified(Double.POSITIVE_INFINITY, 1.0))
        assertFalse(VerifiedDownloadQualification.isQualified(5.0, Double.NaN))
        assertFalse(VerifiedDownloadQualification.isQualified(5.0, 1.01))
    }
}

class VerifiedDownloadRunPolicyTest {

    @Test
    fun manualRunStopsImmediatelyAfterFifthAcceptance() {
        assertFalse(VerifiedDownloadRunPolicy.shouldStopManual(4, 5))
        assertTrue(VerifiedDownloadRunPolicy.shouldStopManual(5, 5))
    }

    @Test
    fun manualRunStopsAfterTenAttemptsEvenWhenFewerThanFivePass() {
        assertFalse(VerifiedDownloadRunPolicy.shouldStopManual(2, 9))
        assertTrue(VerifiedDownloadRunPolicy.shouldStopManual(2, 10))
    }

    @Test
    fun customAndComplexCandidatesAreNotCountedAsDownloadAttempts() {
        assertFalse(VerifiedDownloadRunPolicy.shouldAttemptCandidate(isCustom = true, isComplex = false))
        assertFalse(VerifiedDownloadRunPolicy.shouldAttemptCandidate(isCustom = false, isComplex = true))
        assertFalse(VerifiedDownloadRunPolicy.shouldAttemptCandidate(isCustom = true, isComplex = true))
        assertTrue(VerifiedDownloadRunPolicy.shouldAttemptCandidate(isCustom = false, isComplex = false))
    }

    @Test
    fun automaticRunAndPoolLimitsMatchProductBounds() {
        assertEquals(20, VerifiedDownloadRunPolicy.AUTOMATIC_MAX_ATTEMPTS)
        assertEquals(10, VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE)
        assertEquals(10, VerifiedDownloadRunPolicy.MANUAL_MAX_ATTEMPTS)
        assertEquals(5, VerifiedDownloadRunPolicy.MANUAL_SUCCESS_TARGET)
    }
}

class HealthyGuardPolicyTest {

    @Test
    fun staleProbeResultIsIgnoredAfterSelectionChanges() {
        assertFalse(HealthyGuardPolicy.shouldApplyProbeResult("server-a", "server-b"))
        assertFalse(HealthyGuardPolicy.shouldApplyProbeResult(null, "server-b"))
        assertTrue(HealthyGuardPolicy.shouldApplyProbeResult("server-a", "server-a"))
    }

    @Test
    fun failoverRequiresConfirmedValidatedUnderlyingInternet() {
        assertTrue(HealthyGuardPolicy.shouldSwitch(true))
        assertFalse(HealthyGuardPolicy.shouldSwitch(false))
        assertFalse(HealthyGuardPolicy.shouldSwitch(null))
    }
}
