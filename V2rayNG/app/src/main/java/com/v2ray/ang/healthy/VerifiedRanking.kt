package com.v2ray.ang.healthy

/** Metrics used by the current deterministic Verified ordering; precedence remains provisional. */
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

/** Current deterministic order: throughput desc, stability desc, TTFB asc, latency asc, GUID asc. */
internal object VerifiedRanking {
    private val comparator = compareByDescending<VerifiedRankedServer> { it.isQualified }
        .thenByDescending { it.averageSpeedMbps.takeIf { value -> value.isFinite() } ?: Double.NEGATIVE_INFINITY }
        .thenByDescending { it.stability.takeIf { value -> value.isFinite() } ?: Double.NEGATIVE_INFINITY }
        .thenBy {
            it.ttfbMillis.takeIf { value -> it.testedAt > 0L && value >= 0L } ?: Long.MAX_VALUE
        }
        .thenBy { it.delayMillis.takeIf { value -> value > 0L } ?: Long.MAX_VALUE }
        .thenBy { it.guid }

    fun sort(entries: List<VerifiedRankedServer>): List<VerifiedRankedServer> =
        entries.sortedWith(comparator)

    /** Never returns the active profile as a replacement target. */
    fun replacementTarget(
        entries: List<VerifiedRankedServer>,
        candidate: VerifiedRankedServer,
        protectedGuid: String?,
    ): String? {
        if (!candidate.isQualified) return null

        val weakest = entries.asSequence()
            .filter { it.guid != protectedGuid && it.isQualified }
            .maxWithOrNull(comparator)
            ?: return null

        return weakest.guid.takeIf { comparator.compare(candidate, weakest) < 0 }
    }
}
