package com.v2ray.ang.healthy

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HealthyGuardPolicyTest {

    @Test
    fun anyPositiveRttIsAResponsiveProbeEvenWhenItIsSlow() {
        assertFalse(HealthyGuardPolicy.isProbeFailure(1L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(4_000L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(4_001L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(15_000L))
        assertFalse(HealthyGuardPolicy.isProbeFailure(60_000L))
    }

    @Test
    fun timeoutOrMissingProbeResultIsAFailure() {
        assertTrue(HealthyGuardPolicy.isProbeFailure(0L))
        assertTrue(HealthyGuardPolicy.isProbeFailure(-1L))
    }

    @Test
    fun oneFailedProbeNeverTriggersFailover() {
        assertFalse(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 1, requiredFailures = 2))
    }

    @Test
    fun twoFailedProbesTriggerFailoverOnlyWithValidatedUnderlyingInternet() {
        assertTrue(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(false, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(null, confirmedFailures = 2, requiredFailures = 2))
    }
}
