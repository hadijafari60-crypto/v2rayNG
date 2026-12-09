package com.v2ray.ang.healthy

/** Summary of three independent delay probes for one candidate. */
internal data class VerifiedScore(
    val medianDelayMillis: Long,
    val jitterMillis: Long,
    val rankingScore: Long,
)

/**
 * Conservative, deterministic qualification for the Verified pool.
 *
 * A candidate must succeed in every round, remain within the same 4 s ceiling used by the
 * connection guard, and avoid excessive spread between its fastest and slowest samples.
 * Lower rankingScore is better.
 */
internal object VerifiedScoring {
    const val REQUIRED_ROUNDS = 3
    const val MAX_MEDIAN_DELAY_MS = 4_000L
    const val MIN_JITTER_TOLERANCE_MS = 500L

    fun evaluate(samples: List<Long>): VerifiedScore? {
        if (samples.size != REQUIRED_ROUNDS || samples.any { it <= 0L }) return null

        val sorted = samples.sorted()
        val median = sorted[sorted.lastIndex / 2]
        val jitter = sorted.last() - sorted.first()
        val jitterLimit = maxOf(MIN_JITTER_TOLERANCE_MS, median / 2L)

        if (median > MAX_MEDIAN_DELAY_MS || jitter > jitterLimit) return null

        return VerifiedScore(
            medianDelayMillis = median,
            jitterMillis = jitter,
            rankingScore = median + jitter,
        )
    }
}
