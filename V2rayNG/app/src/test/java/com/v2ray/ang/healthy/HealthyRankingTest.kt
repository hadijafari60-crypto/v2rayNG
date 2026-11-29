package com.v2ray.ang.healthy

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun nonPositiveLimitReturnsNothing() {
        assertTrue(HealthyRanking.top(listOf(ranked("a", "a.example", 10)), limit = 0).isEmpty())
    }
}
