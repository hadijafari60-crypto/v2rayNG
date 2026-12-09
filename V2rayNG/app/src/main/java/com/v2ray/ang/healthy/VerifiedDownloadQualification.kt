package com.v2ray.ang.healthy

import kotlin.math.min

/**
 * The shared admission rule for a pair of bounded download samples.
 *
 * TTFB is deliberately not part of qualification: it is recorded for diagnostics and ranking
 * decisions, but the product criteria define no TTFB pass/fail threshold.
 */
internal data class VerifiedDownloadQualificationResult(
    val averageSpeedMbps: Double,
    val stability: Double,
)

internal object VerifiedDownloadQualification {
    const val MIN_AVERAGE_SPEED_MBPS = 5.0
    const val MIN_STABILITY = 0.70

    fun evaluate(
        firstSampleMbps: Double,
        secondSampleMbps: Double,
    ): VerifiedDownloadQualificationResult? {
        if (!firstSampleMbps.isFinite() || !secondSampleMbps.isFinite()) return null
        if (firstSampleMbps <= 0.0 || secondSampleMbps <= 0.0) return null

        val average = (firstSampleMbps + secondSampleMbps) / 2.0
        val stability = min(firstSampleMbps, secondSampleMbps) /
            maxOf(firstSampleMbps, secondSampleMbps)

        if (!isQualified(average, stability)) return null

        return VerifiedDownloadQualificationResult(
            averageSpeedMbps = average,
            stability = stability,
        )
    }

    fun isQualified(averageSpeedMbps: Double, stability: Double): Boolean =
        averageSpeedMbps.isFinite() &&
            stability.isFinite() &&
            stability in MIN_STABILITY..1.0 &&
            averageSpeedMbps >= MIN_AVERAGE_SPEED_MBPS
}

/** Bounded work policy shared by automatic build/refill and manual confirmation. */
internal object VerifiedDownloadRunPolicy {
    const val VERIFIED_POOL_SIZE = 10
    const val AUTOMATIC_MAX_ATTEMPTS = 20
    const val AUTOMATIC_DEEP_TEST_CONCURRENCY = 2
    const val MANUAL_MAX_ATTEMPTS = 10
    const val MANUAL_SUCCESS_TARGET = 5

    fun shouldAttemptCandidate(isCustom: Boolean, isComplex: Boolean): Boolean =
        !isCustom && !isComplex

    /** Remaining attempts after re-testing the current Verified entries. */
    fun automaticCandidateBudget(attemptedCount: Int): Int =
        (AUTOMATIC_MAX_ATTEMPTS - attemptedCount.coerceAtLeast(0)).coerceAtLeast(0)

    /** Counts only qualified entries; a preserved active-but-unqualified profile is not a pool slot. */
    fun remainingPoolSlots(qualifiedCount: Int): Int =
        (VERIFIED_POOL_SIZE - qualifiedCount.coerceAtLeast(0)).coerceAtLeast(0)

    fun shouldAbortNetworkDependentRun(hasValidatedUnderlyingInternet: Boolean?): Boolean =
        hasValidatedUnderlyingInternet != true

    fun shouldStopManual(acceptedCount: Int, attemptedCount: Int): Boolean =
        acceptedCount >= MANUAL_SUCCESS_TARGET || attemptedCount >= MANUAL_MAX_ATTEMPTS

    fun shouldPublishManualResults(candidateCount: Int, networkFailureCount: Int = 0): Boolean =
        candidateCount > 0 && networkFailureCount == 0
}

/**
 * Admission and publication rules for a staged Verified-pool refresh.
 *
 * Results stay private to the refresh until every required candidate has completed. Any
 * cancellation, pending candidate, unvalidated network, or request-level I/O failure leaves the
 * previously published pool untouched.
 */
internal object VerifiedPoolPolicy {
    fun shouldPublish(
        runCompleted: Boolean,
        pendingExistingCount: Int,
        hasValidatedUnderlyingInternet: Boolean?,
        networkFailureCount: Int,
    ): Boolean =
        runCompleted &&
            pendingExistingCount == 0 &&
            hasValidatedUnderlyingInternet == true &&
            networkFailureCount == 0

    fun admitCandidate(
        current: List<VerifiedRankedServer>,
        candidate: VerifiedRankedServer,
        protectedGuid: String?,
    ): List<VerifiedRankedServer>? {
        if (!candidate.isQualified) return null
        if (current.none { it.guid == candidate.guid } &&
            current.size < VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE
        ) {
            return VerifiedRanking.sort(current + candidate)
        }
        val replacementGuid = VerifiedRanking.replacementTarget(current, candidate, protectedGuid)
            ?: return null
        return VerifiedRanking.sort(current.filterNot { it.guid == replacementGuid } + candidate)
    }
}
