package com.v2ray.ang.healthy

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HealthyRankingTest {

    private fun ranked(guid: String, server: String, delay: Long, remarks: String = guid) =
        RankedServer(
            guid = guid,
            profile = ProfileItem(
                configType = EConfigType.VLESS,
                server = server,
                serverPort = "443",
                remarks = remarks,
            ),
            delayMillis = delay,
        )

    @Test
    fun ranksFastestFirstAndDropsFailures() {
        val result = HealthyRanking.top(
            listOf(
                ranked("a", "a.example", 300),
                ranked("b", "b.example", -1),
                ranked("c", "c.example", 0),
                ranked("d", "d.example", 120),
            ),
            limit = 10,
        )
        assertEquals(listOf("d", "a"), result.map { it.guid })
    }

    @Test
    fun sameEndpointKeepsOnlyFastestCopy() {
        val result = HealthyRanking.top(
            listOf(
                ranked("slow", "same.example", 400, remarks = "first name"),
                ranked("fast", "same.example", 90, remarks = "other name"),
                ranked("other", "other.example", 200),
            ),
            limit = 10,
        )
        assertEquals(listOf("fast", "other"), result.map { it.guid })
    }

    @Test
    fun respectsLimitAndBreaksTiesByGuid() {
        val entries = (1..60).map { ranked("g%02d".format(it), "s$it.example", 100) }
        val result = HealthyRanking.top(entries, limit = HealthyConnect.POOL_SIZE)
        assertEquals(HealthyConnect.POOL_SIZE, result.size)
        assertEquals("g01", result.first().guid)
    }

    @Test
    fun slowPositiveRttDoesNotCountAsProbeFailure() {
        assertFalse(HealthyGuardPolicy.isProbeFailure(1L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(4_000L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(4_001L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(15_000L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(60_000L))
    }

    @Test
    fun nonPositiveRttCountsAsProbeFailure() {
        assertTrue(HealthyGuardPolicy.isProbeFailure(0L))
        assertTrue(HealthyGuardPolicy.isProbeFailure(-1L))
    }

    @Test
    fun oneFailedProbeDoesNotTriggerFailover() {
        assertFalse(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 1, requiredFailures = 2))
    }

    @Test
    fun twoFailedProbesRequireValidatedUnderlyingInternet() {
        assertTrue(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(false, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(null, confirmedFailures = 2, requiredFailures = 2))
    }

    @Test
    fun nonPositiveLimitReturnsNothing() {
        assertTrue(HealthyRanking.top(listOf(ranked("a", "a.example", 10)), limit = 0).isEmpty())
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
    fun ranksByThroughputThenStabilityThenTtfbThenLatencyThenGuid() {
        val result = VerifiedRanking.sort(
            listOf(
                server("e", speed = 10.0, stability = 0.8, ttfb = 100, delay = 100),
                server("d", speed = 9.0, stability = 0.9, ttfb = 100, delay = 100),
                server("c", speed = 9.0, stability = 0.8, ttfb = 120, delay = 100),
                server("b", speed = 9.0, stability = 0.8, ttfb = 100, delay = 300),
                server("a", speed = 9.0, stability = 0.8, ttfb = 100, delay = 200),
            )
        )

        assertEquals(listOf("e", "d", "a", "b", "c"), result.map { it.guid })
    }

    @Test
    fun placesUnqualifiedOrUntestedEntriesAfterQualifiedOnes() {
        val result = VerifiedRanking.sort(
            listOf(
                server("unqualified", speed = 4.9),
                server("untested", testedAt = 0L),
                server("qualified"),
            )
        )

        assertEquals(listOf("qualified", "untested", "unqualified"), result.map { it.guid })
    }

    @Test
    fun treatsZeroTtfbAsAValidMeasuredValue() {
        val result = VerifiedRanking.sort(
            listOf(
                server("slower-ttfb", ttfb = 100L),
                server("zero-ttfb", ttfb = 0L),
            )
        )
        assertEquals(listOf("zero-ttfb", "slower-ttfb"), result.map { it.guid })
    }

    @Test
    fun usesGuidAsFinalStableTieBreaker() {
        val result = VerifiedRanking.sort(listOf(server("z"), server("a"), server("m")))
        assertEquals(listOf("a", "m", "z"), result.map { it.guid })
    }
    @Test
    fun replacesTheWeakestNonSelectedEntryOnlyWhenCandidateRanksHigher() {
        val entries = listOf(
            server("active", speed = 5.5),
            server("middle", speed = 8.0),
            server("weakest", speed = 6.0),
        )

        assertEquals(
            "weakest",
            VerifiedRanking.replacementTarget(
                entries = entries,
                candidate = server("new", speed = 9.0),
                protectedGuid = "active",
            ),
        )
    }

    @Test
    fun neverReplacesTheSelectedActiveEntryEvenWhenItIsWeakest() {
        val entries = listOf(
            server("active", speed = 5.5),
            server("strong", speed = 10.0),
        )

        assertEquals(
            null,
            VerifiedRanking.replacementTarget(
                entries = entries,
                candidate = server("new", speed = 6.0),
                protectedGuid = "active",
            ),
        )
    }

    @Test
    fun doesNotReplaceAnEntryWhenCandidateIsNotStrictlyBetter() {
        val entries = listOf(server("incumbent", speed = 8.0))

        assertEquals(
            null,
            VerifiedRanking.replacementTarget(
                entries = entries,
                candidate = server("new", speed = 8.0),
                protectedGuid = null,
            ),
        )
    }

    @Test
    fun replacementUsesTheApprovedSecondaryRankingCriteria() {
        val entries = listOf(server("weakest", speed = 8.0, stability = 0.75))
        val betterStability = server("candidate", speed = 8.0, stability = 0.90)

        assertEquals(
            "weakest",
            VerifiedRanking.replacementTarget(entries, betterStability, protectedGuid = null),
        )
    }

    @Test
    fun unqualifiedCandidateCannotReplaceAQualifiedEntry() {
        val entries = listOf(server("incumbent", speed = 8.0))

        assertEquals(
            null,
            VerifiedRanking.replacementTarget(
                entries = entries,
                candidate = server("unqualified", speed = 4.9),
                protectedGuid = null,
            ),
        )
    }
}
