package com.v2ray.ang.healthy

import com.v2ray.ang.dto.entities.ProfileItem

/** One tested server. [delayMillis] > 0 means the probe succeeded. */
internal data class RankedServer(
    val guid: String,
    val profile: ProfileItem,
    val delayMillis: Long,
)

internal object HealthyRanking {

    private val byDelay = compareBy<RankedServer>({ it.delayMillis }, { it.guid })

    /**
     * Returns the fastest successful servers, at most [limit], fastest first.
     * Servers that point to the same endpoint (same connection settings, different
     * name or subscription) are collapsed to their fastest copy.
     */
    fun top(entries: List<RankedServer>, limit: Int): List<RankedServer> {
        if (limit <= 0) return emptyList()
        return entries.asSequence()
            .filter { it.delayMillis > 0L }
            .groupBy { it.profile.duplicateIdentity() }
            .values
            .map { group -> group.minWithOrNull(byDelay)!! }
            .sortedWith(byDelay)
            .take(limit)
            .toList()
    }
}
