package com.v2ray.ang.healthy

import kotlin.math.min

/** Result of the two bounded download samples used for Verified admission. */
internal data class VerifiedDownloadQualificationResult(
    val averageSpeedMbps: Double,
    val stability: Double,
)

/** Shared admission rule for initial build, manual verification, and automatic refill. */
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

        return VerifiedDownloadQualificationResult(average, stability)
    }

    fun isQualified(averageSpeedMbps: Double, stability: Double): Boolean =
        averageSpeedMbps.isFinite() &&
            stability.isFinite() &&
            averageSpeedMbps >= MIN_AVERAGE_SPEED_MBPS &&
            stability in MIN_STABILITY..1.0
}

internal object VerifiedDownloadRunPolicy {
    const val VERIFIED_POOL_SIZE = 10
    const val AUTOMATIC_MAX_ATTEMPTS = 20
    const val AUTOMATIC_DEEP_TEST_CONCURRENCY = 2
    const val MANUAL_MAX_ATTEMPTS = 10
    const val MANUAL_SUCCESS_TARGET = 5

    fun shouldAttemptCandidate(isCustom: Boolean, isComplex: Boolean): Boolean =
        !isCustom && !isComplex

    fun automaticCandidateBudget(attemptedCount: Int): Int =
        (AUTOMATIC_MAX_ATTEMPTS - attemptedCount.coerceAtLeast(0)).coerceAtLeast(0)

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
 * Pure pool staging policy. The caller owns persistence and publishes only after a complete,
 * non-cancelled run. This helper never mutates the input lists.
 */
internal object VerifiedPoolProgressPolicy {
    fun visibleEntries(
        qualified: List<VerifiedRankedServer>,
        pending: List<VerifiedRankedServer>,
    ): List<VerifiedRankedServer> =
        VerifiedRanking.sort((qualified + pending).distinctBy { it.guid })
            .take(VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE)

    fun admitCandidate(
        current: List<VerifiedRankedServer>,
        candidate: VerifiedRankedServer,
        protectedGuid: String?,
    ): List<VerifiedRankedServer>? {
        if (!candidate.isQualified || current.any { it.guid == candidate.guid }) return null

        if (current.size < VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE &&
            current.size < VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE
        ) {
            return VerifiedRanking.sort(current + candidate)
        }

        val replacementGuid = VerifiedRanking.replacementTarget(current, candidate, protectedGuid)
            ?: return null

        return VerifiedRanking.sort(current.filterNot { it.guid == replacementGuid } + candidate)
    }
}
