package com.v2ray.ang.healthy

import com.v2ray.ang.util.BoundedDownloadException
import com.v2ray.ang.util.BoundedDownloadResult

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

class VerifiedDownloadComparisonPolicyTest {

    @Test
    fun splitsSamePayloadBudgetAcrossFourParallelStreams() {
        val chunks = VerifiedDownloadComparisonPolicy.splitByteBudget(512 * 1024, 4)

        assertEquals(listOf(128 * 1024, 128 * 1024, 128 * 1024, 128 * 1024), chunks)
        assertEquals(512 * 1024, requireNotNull(chunks).sum())
    }

    @Test
    fun distributesRemainderWithoutExceedingTotalBudget() {
        val chunks = requireNotNull(VerifiedDownloadComparisonPolicy.splitByteBudget(10, 4))

        assertEquals(listOf(3, 3, 2, 2), chunks)
        assertEquals(10, chunks.sum())
    }

    @Test
    fun rejectsInvalidParallelByteBudgets() {
        assertNull(VerifiedDownloadComparisonPolicy.splitByteBudget(0, 4))
        assertNull(VerifiedDownloadComparisonPolicy.splitByteBudget(3, 4))
        assertNull(VerifiedDownloadComparisonPolicy.splitByteBudget(10, 1))
    }

    @Test
    fun computesAggregateThroughputAndRejectsInvalidMeasurements() {
        assertEquals(4.194304, VerifiedDownloadComparisonPolicy.throughputMbps(512 * 1024, 1_000)!!, 0.000001)
        assertNull(VerifiedDownloadComparisonPolicy.throughputMbps(0, 1_000))
        assertNull(VerifiedDownloadComparisonPolicy.throughputMbps(100, 0))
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
    fun emptyManualCandidateSetDoesNotPublishOrReplaceTheExistingPool() {
        assertFalse(VerifiedDownloadRunPolicy.shouldPublishManualResults(0))
        assertTrue(VerifiedDownloadRunPolicy.shouldPublishManualResults(1))
        assertFalse(VerifiedDownloadRunPolicy.shouldPublishManualResults(1, networkFailureCount = 1))
        assertFalse(VerifiedDownloadRunPolicy.shouldPublishManualResults(10, networkFailureCount = 2))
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
        assertEquals(2, VerifiedDownloadRunPolicy.AUTOMATIC_DEEP_TEST_CONCURRENCY)
        assertEquals(10, VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE)
        assertEquals(10, VerifiedDownloadRunPolicy.MANUAL_MAX_ATTEMPTS)
        assertEquals(5, VerifiedDownloadRunPolicy.MANUAL_SUCCESS_TARGET)
    }

    @Test
    fun automaticCandidateBudgetIncludesExistingVerifiedAttempts() {
        assertEquals(20, VerifiedDownloadRunPolicy.automaticCandidateBudget(0))
        assertEquals(10, VerifiedDownloadRunPolicy.automaticCandidateBudget(10))
        assertEquals(0, VerifiedDownloadRunPolicy.automaticCandidateBudget(20))
        assertEquals(0, VerifiedDownloadRunPolicy.automaticCandidateBudget(25))
    }

    @Test
    fun remainingCapacityCountsOnlyQualifiedPoolEntries() {
        assertEquals(1, VerifiedDownloadRunPolicy.remainingPoolSlots(9))
        assertEquals(0, VerifiedDownloadRunPolicy.remainingPoolSlots(10))
        assertEquals(0, VerifiedDownloadRunPolicy.remainingPoolSlots(11))
    }

    @Test
    fun abortsNetworkDependentRunWhenUnderlyingInternetIsNotValidated() {
        assertFalse(VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(true))
        assertTrue(VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(false))
        assertTrue(VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(null))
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
    fun changingSelectedServerResetsFailureConfirmationSequence() {
        assertTrue(HealthyGuardPolicy.shouldResetFailureSequence("server-a", "server-b"))
        assertTrue(HealthyGuardPolicy.shouldResetFailureSequence(null, "server-a"))
        assertFalse(HealthyGuardPolicy.shouldResetFailureSequence("server-a", "server-a"))
        assertFalse(HealthyGuardPolicy.shouldResetFailureSequence(null, null))
    }

    @Test
    fun failoverRequiresConfirmedValidatedUnderlyingInternet() {
        assertTrue(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(true, confirmedFailures = 1, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(false, confirmedFailures = 2, requiredFailures = 2))
        assertFalse(HealthyGuardPolicy.shouldSwitch(null, confirmedFailures = 2, requiredFailures = 2))
    }

    @Test
    fun exhaustedPoolNoticeIsDeduplicatedPerEvent() {
        assertTrue(HealthyGuardPolicy.shouldNotifyNoBackup(null, "pool-a"))
        assertFalse(HealthyGuardPolicy.shouldNotifyNoBackup("pool-a", "pool-a"))
        assertTrue(HealthyGuardPolicy.shouldNotifyNoBackup("pool-a", "pool-b"))
        assertFalse(HealthyGuardPolicy.shouldNotifyNoBackup(null, ""))
    }

    @Test
    fun selectsRemainingPickerCandidateBeforeAnyBackup() {
        val candidates = (1..7).map { HealthyGuardCandidate("server-$it", "Server $it") }

        val selection = HealthyGuardPolicy.selectNext(
            currentGuid = "server-1",
            orderedCandidates = candidates,
            unavailableGuids = setOf("server-1"),
        )

        assertEquals("server-2", selection?.candidate?.guid)
        assertFalse(requireNotNull(selection).isBackup)
    }

    @Test
    fun selectsFirstBackupOnlyAfterAllPickerCandidatesAreUnavailable() {
        val candidates = (1..7).map { HealthyGuardCandidate("server-$it", "Server $it") }

        val selection = HealthyGuardPolicy.selectNext(
            currentGuid = "server-1",
            orderedCandidates = candidates,
            unavailableGuids = (1..5).mapTo(HashSet()) { "server-$it" },
        )

        assertEquals("server-6", selection?.candidate?.guid)
        assertTrue(requireNotNull(selection).isBackup)
    }

    @Test
    fun skipsUnavailableAndCurrentCandidatesAndReturnsNullWhenExhausted() {
        val candidates = (1..6).map { HealthyGuardCandidate("server-$it", "Server $it") }

        val selection = HealthyGuardPolicy.selectNext(
            currentGuid = "server-1",
            orderedCandidates = candidates,
            unavailableGuids = (1..6).mapTo(HashSet()) { "server-$it" },
        )

        assertNull(selection)
    }

    @Test
    fun doesNotUseBackupWhileAnyPickerCandidateRemainsAvailable() {
        val candidates = (1..8).map { HealthyGuardCandidate("server-$it", "Server $it") }

        val selection = HealthyGuardPolicy.selectNext(
            currentGuid = "server-1",
            orderedCandidates = candidates,
            unavailableGuids = setOf("server-1", "server-2", "server-3", "server-4"),
        )

        assertEquals("server-5", selection?.candidate?.guid)
        assertFalse(requireNotNull(selection).isBackup)
    }
}


class VerifiedGroupBootstrapPolicyTest {

    @Test
    fun createsVerifiedGroupOnlyWhenItDoesNotAlreadyExist() {
        assertTrue(VerifiedGroupBootstrapPolicy.shouldCreateGroup(groupAlreadyExists = false))
        assertFalse(VerifiedGroupBootstrapPolicy.shouldCreateGroup(groupAlreadyExists = true))
    }
}

class VerifiedDownloadEndpointPolicyTest {

    @Test
    fun fallsBackToFullBudgetWhenFirstSampleFailsBeforeReceivingPayload() {
        val failures = listOf(
            BoundedDownloadException(0, 120, "connection"),
            BoundedDownloadException(0, 120, "connect_or_socks"),
            BoundedDownloadException(0, 120, "tls"),
            BoundedDownloadException(0, 250, "headers", httpStatus = 200),
            BoundedDownloadException(0, 250, "http", httpStatus = 503),
            BoundedDownloadException(0, 400, "body", httpStatus = 200),
        )
        failures.forEach { failure ->
            assertEquals(
                512 * 1024,
                VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                    1, failure, 512 * 1024, 256 * 1024,
                ),
            )
        }
    }

    @Test
    fun partialBodyFailureUsesOnlyRemainingPayloadBudget() {
        val receivedFromPrimary = 100 * 1024
        val failure = BoundedDownloadException(receivedFromPrimary, 20_000, "body", httpStatus = 200)
        val fallbackBudget = VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
            1, failure, 512 * 1024, 256 * 1024,
        )
        assertEquals(412 * 1024, fallbackBudget)
        assertTrue(receivedFromPrimary + requireNotNull(fallbackBudget) <= 512 * 1024)
    }

    @Test
    fun combinesPartialPrimaryBodyBytesAndDurationWithFallback() {
        val failure = BoundedDownloadException(
            bytesReceived = 100 * 1024,
            elapsedMillis = 20_000,
            phase = "body",
            httpStatus = 200,
            ttfbMillis = 100,
        )
        val fallback = BoundedDownloadResult(
            bytesReceived = 412 * 1024,
            durationMillis = 100,
            ttfbMillis = 80,
        )

        val combined = requireNotNull(
            VerifiedDownloadEndpointPolicy.combinePartialBodyFailureWithFallback(failure, fallback),
        )

        assertEquals(512 * 1024, combined.bytesReceived)
        assertEquals(20_000L, combined.durationMillis)
        assertEquals(100L, combined.ttfbMillis)
    }

    @Test
    fun usesFallbackTtfbWhenPrimaryFailureDidNotCaptureIt() {
        val failure = BoundedDownloadException(
            bytesReceived = 64 * 1024,
            elapsedMillis = 1_000,
            phase = "body",
        )
        val fallback = BoundedDownloadResult(192 * 1024, 500, 75)

        val combined = requireNotNull(
            VerifiedDownloadEndpointPolicy.combinePartialBodyFailureWithFallback(failure, fallback),
        )

        assertEquals(256 * 1024, combined.bytesReceived)
        assertEquals(1_500L, combined.durationMillis)
        assertEquals(75L, combined.ttfbMillis)
    }

    @Test
    fun doesNotCombineNonBodyOrZeroByteFailures() {
        val fallback = BoundedDownloadResult(256 * 1024, 500, 75)
        val failures = listOf(
            BoundedDownloadException(64 * 1024, 1_000, "tls", ttfbMillis = 100),
            BoundedDownloadException(0, 1_000, "body", ttfbMillis = 100),
            BoundedDownloadException(64 * 1024, 0, "body", ttfbMillis = 100),
        )

        failures.forEach { failure ->
            assertNull(
                VerifiedDownloadEndpointPolicy.combinePartialBodyFailureWithFallback(failure, fallback),
            )
        }
    }

    @Test
    fun combinedThroughputIncludesTimeSpentOnStalledPrimaryBody() {
        val failure = BoundedDownloadException(
            bytesReceived = 100 * 1024,
            elapsedMillis = 20_000,
            phase = "body",
            ttfbMillis = 100,
        )
        val fallback = BoundedDownloadResult(412 * 1024, 100, 80)
        val combined = requireNotNull(
            VerifiedDownloadEndpointPolicy.combinePartialBodyFailureWithFallback(failure, fallback),
        )

        val combinedMbps = VerifiedDownloadComparisonPolicy.throughputMbps(
            combined.bytesReceived, combined.durationMillis,
        )
        val fallbackOnlyMbps = VerifiedDownloadComparisonPolicy.throughputMbps(
            fallback.bytesReceived, fallback.durationMillis,
        )

        val measuredMbps = requireNotNull(combinedMbps)
        assertEquals(0.2097152, measuredMbps, 0.000001)
        assertTrue(requireNotNull(fallbackOnlyMbps) > measuredMbps)
    }

    @Test
    fun acceptsFallbackWhenRemainingPayloadEqualsMinimumSampleSize() {
        val failure = BoundedDownloadException(256 * 1024, 20_000, "body", httpStatus = 200)
        assertEquals(
            256 * 1024,
            VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                1, failure, 512 * 1024, 256 * 1024,
            ),
        )
    }

    @Test
    fun rejectsFallbackWhenRemainingPayloadCannotFormMinimumSample() {
        val failure = BoundedDownloadException(300 * 1024, 20_000, "body", httpStatus = 200)
        assertNull(
            VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                1, failure, 512 * 1024, 256 * 1024,
            ),
        )
    }

    @Test
    fun fallbackIsNeverAllowedForSecondSampleOrUnknownFailurePhase() {
        val bodyFailure = BoundedDownloadException(128 * 1024, 500, "body", httpStatus = 200)
        assertNull(
            VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                2, bodyFailure, 512 * 1024, 256 * 1024,
            ),
        )
        val unknownFailure = BoundedDownloadException(0, 100, "qualification")
        assertNull(
            VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                1, unknownFailure, 512 * 1024, 256 * 1024,
            ),
        )
    }

    @Test
    fun rejectsInvalidPayloadBudgets() {
        val failure = BoundedDownloadException(0, 100, "connection")
        assertNull(
            VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                1, failure, 512 * 1024, 0,
            ),
        )
        assertNull(
            VerifiedDownloadEndpointPolicy.alternateEndpointByteBudget(
                1, failure, 128 * 1024, 256 * 1024,
            ),
        )
    }
}


class VerifiedPoolProgressPolicyTest {

    private fun entry(
        guid: String,
        speed: Double,
        stability: Double = 1.0,
        ttfb: Long = 100L,
        latency: Long = 100L,
    ) = VerifiedRankedServer(
        guid = guid,
        averageSpeedMbps = speed,
        stability = stability,
        ttfbMillis = ttfb,
        delayMillis = latency,
        testedAt = 1L,
    )

    @Test
    fun keepsUntestedEntriesVisibleWhenAnotherEntryCompletes() {
        val passed = listOf(entry("passed", 8.0))
        val pending = listOf(entry("pending-a", 7.0), entry("pending-b", 6.0))

        val visible = VerifiedPoolProgressPolicy.visibleEntries(passed, pending)

        assertEquals(setOf("passed", "pending-a", "pending-b"), visible.map { it.guid }.toSet())
    }

    @Test
    fun removesOnlyEntriesOmittedAfterTheirOwnRetest() {
        val previous = listOf(entry("failed", 6.0), entry("pending", 7.0))
        val passed = listOf(entry("passed", 8.0))
        val stillPending = previous.filterNot { it.guid == "failed" }

        val visible = VerifiedPoolProgressPolicy.visibleEntries(passed, stillPending)

        assertEquals(setOf("passed", "pending"), visible.map { it.guid }.toSet())
        assertFalse(visible.any { it.guid == "failed" })
    }

    @Test
    fun fillsAvailableSlotBeforeConsideringReplacement() {
        val current = (1..9).map { entry("server-$it", 6.0 + it / 10.0) }
        val candidate = entry("new", 5.0)

        val next = VerifiedPoolProgressPolicy.admitCandidate(current, candidate, protectedGuid = null)

        assertEquals(10, next?.size)
        assertTrue(requireNotNull(next).any { it.guid == "new" })
    }

    @Test
    fun replacesOnlyWeakestNonSelectedEntryWhenCandidateRanksHigher() {
        val current = (1..10).map { entry("server-$it", 5.0 + it) }
        val candidate = entry("new", 20.0)

        val next = VerifiedPoolProgressPolicy.admitCandidate(
            current = current,
            candidate = candidate,
            protectedGuid = "server-10",
        )

        val admitted = requireNotNull(next)
        assertEquals(10, admitted.size)
        assertTrue(admitted.any { it.guid == "new" })
        assertTrue(admitted.any { it.guid == "server-10" })
        assertFalse(admitted.any { it.guid == "server-9" })
    }

    @Test
    fun rejectsCandidateThatDoesNotOutrankReplaceableEntry() {
        val current = (1..10).map { entry("server-$it", 6.0 + it) }
        val candidate = entry("new", 5.0)

        assertNull(
            VerifiedPoolProgressPolicy.admitCandidate(current, candidate, protectedGuid = "server-1"),
        )
    }
}
