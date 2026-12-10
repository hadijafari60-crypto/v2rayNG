package com.v2ray.ang.healthy

import com.v2ray.ang.dto.entities.ProfileItem

/** One Healthy candidate with its latest successful delay measurement. */
internal data class RankedServer(
    val guid: String,
    val profile: ProfileItem,
    val delayMillis: Long,
)

/** Fastest-first Healthy ordering with duplicate connection identities collapsed. */
internal object HealthyRanking {
    private val byDelay = compareBy<RankedServer>({ it.delayMillis }, { it.guid })

    fun top(entries: List<RankedServer>, limit: Int): List<RankedServer> {
        if (limit <= 0) return emptyList()
        return entries.asSequence()
            .filter { it.delayMillis > 0L }
            .groupBy { it.profile.duplicateIdentity() }
            .values
            .mapNotNull { group -> group.minWithOrNull(byDelay) }
            .sortedWith(byDelay)
            .take(limit)
            .toList()
    }
}
