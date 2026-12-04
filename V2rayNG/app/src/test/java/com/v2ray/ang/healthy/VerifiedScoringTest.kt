package com.v2ray.ang.healthy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VerifiedScoringTest {

    @Test
    fun stableThreeRoundCandidateIsAccepted() {
        val result = VerifiedScoring.evaluate(listOf(120L, 130L, 125L))

        assertEquals(125L, result?.medianDelayMillis)
        assertEquals(10L, result?.jitterMillis)
        assertEquals(135L, result?.rankingScore)
    }

    @Test
    fun anyFailedRoundRejectsCandidate() {
        assertNull(VerifiedScoring.evaluate(listOf(120L, -1L, 125L)))
        assertNull(VerifiedScoring.evaluate(listOf(120L, 0L, 125L)))
    }

    @Test
    fun missingRoundRejectsCandidate() {
        assertNull(VerifiedScoring.evaluate(listOf(120L, 125L)))
    }

    @Test
    fun excessiveJitterRejectsCandidate() {
        assertNull(VerifiedScoring.evaluate(listOf(100L, 900L, 110L)))
    }

    @Test
    fun medianAboveGuardCeilingRejectsCandidate() {
        assertNull(VerifiedScoring.evaluate(listOf(4_001L, 4_010L, 4_020L)))
    }

    @Test
    fun rankingUsesMedianPlusJitter() {
        val stable = VerifiedScoring.evaluate(listOf(100L, 110L, 105L))!!
        val slower = VerifiedScoring.evaluate(listOf(200L, 205L, 210L))!!

        assertEquals(115L, stable.rankingScore)
        assertEquals(215L, slower.rankingScore)
    }
}
