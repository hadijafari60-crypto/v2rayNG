package com.v2ray.ang.healthy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VerifiedDownloadQualificationTest {
    @Test
    fun acceptsMinimumAverageAndExactStabilityBoundaries() {
        val result = requireNotNull(VerifiedDownloadQualification.evaluate(4.117647058823529, 5.882352941176471))
        assertEquals(5.0, result.averageSpeedMbps, 0.000001)
        assertEquals(0.70, result.stability, 0.000001)
    }

    @Test
    fun acceptsExactFiveMbpsAndSeventyPercentStability() {
        val result = requireNotNull(VerifiedDownloadQualification.evaluate(7.0, 10.0))
        assertEquals(8.5, result.averageSpeedMbps, 0.000001)
        assertEquals(0.70, result.stability, 0.000001)
    }

    @Test
    fun rejectsInsufficientSpeedOrStability() {
        assertNull(VerifiedDownloadQualification.evaluate(4.9, 4.9))
        assertNull(VerifiedDownloadQualification.evaluate(3.0, 7.0))
    }

    @Test
    fun rejectsInvalidSamplesAndMetrics() {
        assertNull(VerifiedDownloadQualification.evaluate(0.0, 10.0))
        assertNull(VerifiedDownloadQualification.evaluate(Double.NaN, 10.0))
        assertFalse(VerifiedDownloadQualification.isQualified(Double.POSITIVE_INFINITY, 1.0))
        assertFalse(VerifiedDownloadQualification.isQualified(5.0, 1.01))
    }
}

class VerifiedDownloadRunPolicyTest {
    @Test
    fun enforcesAutomaticAndManualBudgets() {
        assertEquals(20, VerifiedDownloadRunPolicy.automaticCandidateBudget(0))
        assertEquals(0, VerifiedDownloadRunPolicy.automaticCandidateBudget(20))
        assertEquals(10, VerifiedDownloadRunPolicy.remainingPoolSlots(0))
        assertEquals(0, VerifiedDownloadRunPolicy.remainingPoolSlots(10))
        assertTrue(VerifiedDownloadRunPolicy.shouldStopManual(5, 5))
        assertTrue(VerifiedDownloadRunPolicy.shouldStopManual(2, 10))
        assertFalse(VerifiedDownloadRunPolicy.shouldStopManual(4, 9))
    }

    @Test
    fun requiresValidatedUnderlyingInternetForNetworkRuns() {
        assertFalse(VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(true))
        assertTrue(VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(false))
        assertTrue(VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(null))
    }

    @Test
    fun failedManualRunMustNotPublishStagedResults() {
        assertTrue(VerifiedDownloadRunPolicy.shouldPublishManualResults(1))
        assertFalse(VerifiedDownloadRunPolicy.shouldPublishManualResults(0))
        assertFalse(VerifiedDownloadRunPolicy.shouldPublishManualResults(5, networkFailureCount = 1))
    }
}

class VerifiedRankingTest {
    private fun server(
        guid: String,
        speed: Double = 8.0,
        stability: Double = 0.8,
        ttfb: Long = 100L,
        delay: Long = 200L,
        testedAt: Long = 1L,
    ) = VerifiedRankedServer(guid, speed, stability, ttfb, delay, testedAt)

    @Test
    fun sortsByApprovedDeterministicOrder() {
        val sorted = VerifiedRanking.sort(
            listOf(
                server("z", speed = 9.0, stability = 0.8, ttfb = 100, delay = 200),
                server("a", speed = 9.0, stability = 0.8, ttfb = 100, delay = 200),
                server("fastest", speed = 10.0),
                server("stable", speed = 9.0, stability = 0.9),
            ),
        )
        assertEquals(listOf("fastest", "stable", "a", "z"), sorted.map { it.guid })
    }

    @Test
    fun qualificationAndLatencyAreRequiredForEligibility() {
        val sorted = VerifiedRanking.sort(
            listOf(server("unqualified", speed = 4.9), server("untested", testedAt = 0), server("valid")),
        )
        assertEquals(listOf("valid", "untested", "unqualified"), sorted.map { it.guid })
    }

    @Test
    fun replacementProtectsSelectedProfileAndRequiresStrictImprovement() {
        val entries = listOf(server("active", speed = 5.5), server("weak", speed = 6.0))
        assertEquals("weak", VerifiedRanking.replacementTarget(entries, server("new", speed = 9.0), "active"))
        assertNull(VerifiedRanking.replacementTarget(entries, server("new", speed = 5.5), "active"))
        assertNull(VerifiedRanking.replacementTarget(entries, server("new", speed = 9.0), "weak"))
    }

    @Test
    fun poolProgressIsBoundedAndDoesNotMutatePreviousSnapshot() {
        val current = (1..10).map { server("s$it", speed = 10.0 - it / 10.0) }
        val snapshot = current.toList()
        val rejected = VerifiedPoolProgressPolicy.admitCandidate(current, server("poor", speed = 4.0), null)
        assertNull(rejected)
        assertEquals(snapshot, current)
        assertEquals(10, VerifiedPoolProgressPolicy.visibleEntries(current, listOf(server("pending", speed = 10.0))).size)
    }
}
