package com.v2ray.ang.healthy

/** Metrics used by the single approved ordering for the Verified pool and picker. */
internal data class VerifiedRankedServer(
    val guid: String,
    val averageSpeedMbps: Double,
    val stability: Double,
    val ttfbMillis: Long,
    val delayMillis: Long,
    val testedAt: Long,
) {
    val isQualified: Boolean
        get() = testedAt > 0L &&
            delayMillis > 0L &&
            VerifiedDownloadQualification.isQualified(averageSpeedMbps, stability)
}

/**
 * Deterministic Verified order:
 * throughput descending, stability descending, TTFB ascending, latency ascending, GUID ascending.
 * Qualification is an eligibility gate, not a scoring dimension; ineligible legacy entries trail
 * all qualified entries until the pool cleanup path removes them.
 */
internal object VerifiedRanking {
    private val comparator = compareByDescending<VerifiedRankedServer> { it.isQualified }
        .thenByDescending { it.averageSpeedMbps.takeIf { value -> value.isFinite() } ?: Double.NEGATIVE_INFINITY }
        .thenByDescending { it.stability.takeIf { value -> value.isFinite() } ?: Double.NEGATIVE_INFINITY }
        .thenBy { server ->
            server.ttfbMillis.takeIf { server.testedAt > 0L && it >= 0L } ?: Long.MAX_VALUE
        }
        .thenBy { it.delayMillis.takeIf { value -> value > 0L } ?: Long.MAX_VALUE }
        .thenBy { it.guid }

    fun sort(entries: List<VerifiedRankedServer>): List<VerifiedRankedServer> =
        entries.sortedWith(comparator)

    /**
     * Returns the weakest replaceable GUID only when [candidate] strictly outranks it.
     * The selected active profile is protected even when it is the weakest pool member.
     */
    fun replacementTarget(
        entries: List<VerifiedRankedServer>,
        candidate: VerifiedRankedServer,
        protectedGuid: String?,
    ): String? {
        if (!candidate.isQualified) return null
        val weakest = entries
            .asSequence()
            .filter { it.guid != protectedGuid && it.isQualified }
            .maxWithOrNull(comparator)
            ?: return null
        return weakest.guid.takeIf { comparator.compare(candidate, weakest) < 0 }
    }
}
