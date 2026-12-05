package com.v2ray.ang.healthy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RefreshPolicyTest {

    private val hour = RefreshPolicy.INTERVAL_MS

    @Test
    fun neverRefreshedIsStale() {
        assertTrue(RefreshPolicy.isStale(0L, now = 5_000L))
    }

    @Test
    fun freshWithinTheHourIsNotStale() {
        val last = 10_000_000L
        assertFalse(RefreshPolicy.isStale(last, now = last + hour - 1))
        assertTrue(RefreshPolicy.isStale(last, now = last + hour))
    }

    @Test
    fun nextCheckWaitsForTheRestOfTheHourButNeverLessThanMinimum() {
        val last = 10_000_000L
        assertEquals(hour / 2, RefreshPolicy.nextCheckDelay(last, now = last + hour / 2))
        assertEquals(RefreshPolicy.MIN_WAIT_MS, RefreshPolicy.nextCheckDelay(last, now = last + hour * 2))
        assertEquals(RefreshPolicy.MIN_WAIT_MS, RefreshPolicy.nextCheckDelay(0L, now = 1L))
    }

    @Test
    fun completedRefreshStartsTheHourlyWindowEvenWhenNoServerQualifies() {
        val completedAt = 20_000_000L
        assertFalse(RefreshPolicy.isStale(completedAt, now = completedAt + RefreshPolicy.MIN_WAIT_MS))
        assertEquals(
            hour - RefreshPolicy.MIN_WAIT_MS,
            RefreshPolicy.nextCheckDelay(completedAt, now = completedAt + RefreshPolicy.MIN_WAIT_MS),
        )
    }
}
