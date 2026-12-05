package com.v2ray.ang.healthy

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HealthyGuardPolicyTest {

    @Test
    fun switchesOnlyAfterConfirmedFailuresAndValidatedInternet() {
        assertFalse(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 1, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(false, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(null, confirmedFailures = 2, requiredFailures = 2))
        assertTrue(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 2, requiredFailures = 0))
    }

    @Test
    fun deduplicatesTheSameExhaustedPoolEventButAllowsANewEvent() {
        assertTrue(HealthyGuardPolicy.shouldNotifyNoBackup(previousEventKey = null, currentEventKey = "event-a"))
        assertFalse(HealthyGuardPolicy.shouldNotifyNoBackup(previousEventKey = "event-a", currentEventKey = "event-a"))
        assertTrue(HealthyGuardPolicy.shouldNotifyNoBackup(previousEventKey = "event-a", currentEventKey = "event-b"))
        assertFalse(HealthyGuardPolicy.shouldNotifyNoBackup(previousEventKey = null, currentEventKey = ""))
    }
}
