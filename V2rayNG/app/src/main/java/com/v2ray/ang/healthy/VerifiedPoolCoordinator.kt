package com.v2ray.ang.healthy

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class VerifiedPoolRunSummary(
    val attempted: Int,
    val qualified: Int,
    val published: Int,
    val refillRecommended: Boolean = false,
)

private data class VerifiedPoolCandidate(
    val sourceGuid: String,
    val targetGuid: String,
    val profile: ProfileItem,
    val latencyMillis: Long,
    val previousSpeedMbps: Double = 0.0,
    val previousStability: Double = 0.0,
    val previousTtfbMillis: Long = 0L,
    val previousTestedAt: Long = 0L,
    val result: VerifiedDownloadResult? = null,
) {
    fun ranked(): VerifiedRankedServer = VerifiedRankedServer(
        guid = targetGuid,
        averageSpeedMbps = result?.speedMbps ?: previousSpeedMbps,
        stability = result?.stability ?: previousStability,
        ttfbMillis = result?.averageTtfbMillis ?: previousTtfbMillis,
        delayMillis = latencyMillis,
        testedAt = result?.testedAt ?: previousTestedAt,
    )
}

/**
 * Owns serialized manual and automatic Verified runs.
 *
 * Results are staged in memory. Storage is changed only after a run reaches a publishable result;
 * cancellation and loss of validated underlying connectivity leave the prior pool untouched.
 */
internal class VerifiedPoolCoordinator(context: Context) {
    private val appContext = context.applicationContext
    private val operationMutex = Mutex()
    private val worker by lazy { VerifiedDownloadWorker(appContext) }

    suspend fun runAutomaticRefresh(): VerifiedPoolRunSummary = operationMutex.withLock {
        requireValidatedUnderlyingInternet()
        withContext(Dispatchers.IO) { syncHealthyPoolFromKnownResults() }

        val current = withContext(Dispatchers.IO) { readCurrentVerifiedCandidates() }
        val attemptedIdentities = current.mapTo(HashSet()) { it.profile.duplicateIdentity() }
        val selectedGuid = withContext(Dispatchers.IO) { MmkvManager.getSelectServer() }
        if (selectedGuid != null) {
            withContext(Dispatchers.IO) { MmkvManager.decodeServerConfig(selectedGuid) }
                ?.let { attemptedIdentities.add(it.duplicateIdentity()) }
        }
        val staged = LinkedHashMap<String, VerifiedPoolCandidate>()
        var attempts = 0

        suspend fun testBatch(batch: List<VerifiedPoolCandidate>) {
            if (batch.isEmpty()) return
            val outcomes = coroutineScope {
                batch.map { candidate ->
                    async(Dispatchers.IO) {
                        val result = try {
                            worker.test(candidate.sourceGuid)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: IOException) {
                            requireValidatedUnderlyingInternet()
                            null
                        }
                        candidate.copy(result = result)
                    }
                }.awaitAll()
            }
            outcomes.forEach { outcome ->
                outcome.result?.let { staged[outcome.targetGuid] = outcome }
            }
        }

        // Retest existing members first. An existing GUID remains stable across refreshes.
        for (batch in current.chunked(VerifiedDownloadRunPolicy.AUTOMATIC_DEEP_TEST_CONCURRENCY)) {
            if (staged.size >= VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE) break
            if (attempts >= VerifiedDownloadRunPolicy.AUTOMATIC_MAX_ATTEMPTS) break
            val remaining = VerifiedDownloadRunPolicy.AUTOMATIC_MAX_ATTEMPTS - attempts
            val selectedBatch = batch.take(remaining)
            attempts += selectedBatch.size
            testBatch(selectedBatch)
        }

        if (staged.size < VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE &&
            attempts < VerifiedDownloadRunPolicy.AUTOMATIC_MAX_ATTEMPTS
        ) {
            val healthy = withContext(Dispatchers.IO) {
                readHealthyCandidates(attemptedIdentities)
            }
            val remaining = VerifiedDownloadRunPolicy.automaticCandidateBudget(attempts)
            for (batch in healthy.take(remaining).chunked(VerifiedDownloadRunPolicy.AUTOMATIC_DEEP_TEST_CONCURRENCY)) {
                if (staged.size >= VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE) break
                requireValidatedUnderlyingInternet()
                attempts += batch.size
                testBatch(batch)
            }
        }

        requireValidatedUnderlyingInternet()
        if (staged.isEmpty()) {
            return@withLock VerifiedPoolRunSummary(attempts, 0, 0)
        }

        val published = withContext(Dispatchers.IO) {
            publish(staged.values.toList(), current.mapTo(HashSet()) { it.sourceGuid })
        }
        VerifiedPoolRunSummary(attempts, staged.size, published)
    }

    suspend fun runManualDeepTest(): VerifiedPoolRunSummary = operationMutex.withLock {
        requireValidatedUnderlyingInternet()
        val candidates = withContext(Dispatchers.IO) {
            readCurrentVerifiedCandidates()
                .sortedWith(compareBy<VerifiedPoolCandidate>({ it.latencyMillis }, { it.sourceGuid }))
                .take(VerifiedDownloadRunPolicy.MANUAL_MAX_ATTEMPTS)
        }
        if (candidates.isEmpty()) {
            return@withLock VerifiedPoolRunSummary(0, 0, 0, refillRecommended = true)
        }

        val staged = ArrayList<VerifiedPoolCandidate>(VerifiedDownloadRunPolicy.MANUAL_SUCCESS_TARGET)
        var attempts = 0
        for (candidate in candidates) {
            requireValidatedUnderlyingInternet()
            attempts++
            val result = try {
                worker.test(candidate.sourceGuid)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IOException) {
                requireValidatedUnderlyingInternet()
                null
            }
            if (result != null) staged += candidate.copy(result = result)
            if (VerifiedDownloadRunPolicy.shouldStopManual(staged.size, attempts)) break
        }

        requireValidatedUnderlyingInternet()
        if (staged.isEmpty()) {
            // A completely unsuccessful manual run must not erase a previously usable pool.
            return@withLock VerifiedPoolRunSummary(attempts, 0, 0, refillRecommended = true)
        }

        val published = withContext(Dispatchers.IO) {
            publish(staged, candidates.take(attempts).mapTo(HashSet()) { it.sourceGuid })
        }
        VerifiedPoolRunSummary(
            attempted = attempts,
            qualified = staged.size,
            published = published,
            refillRecommended = staged.size < VerifiedDownloadRunPolicy.MANUAL_SUCCESS_TARGET,
        )
    }

    private suspend fun requireValidatedUnderlyingInternet() {
        val valid = withContext(Dispatchers.IO) {
            val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@withContext false
            manager.allNetworks.any { network ->
                val capabilities = manager.getNetworkCapabilities(network) ?: return@any false
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                    !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        }
        if (!valid) throw IOException("Validated underlying internet is unavailable")
    }

    /**
     * Rebuilds the bounded Healthy discovery group from profiles with a previously successful
     * latency result. It does not claim to perform new latency probes.
     */
    private fun syncHealthyPoolFromKnownResults() {
        val existingGuids = MmkvManager.decodeServerList(HEALTHY_GROUP_ID).distinct()
        val existingByIdentity = existingGuids.mapNotNull { guid ->
            MmkvManager.decodeServerConfig(guid)?.let { it.duplicateIdentity() to guid }
        }.toMap()
        val selectedGuid = MmkvManager.getSelectServer()
        val selectedExisting = selectedGuid?.takeIf { it in existingGuids }?.let { guid ->
            MmkvManager.decodeServerConfig(guid)?.let { profile ->
                val info = MmkvManager.decodeServerAffiliationInfo(guid)
                Triple(guid, profile, info?.testDelayMillis ?: 0L)
            }
        }

        val candidates = MmkvManager.decodeAllServerList().distinct().mapNotNull { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            if (profile.subscriptionId == HEALTHY_GROUP_ID ||
                profile.subscriptionId == VERIFIED_GROUP_ID ||
                !isEligibleProfile(profile)
            ) return@mapNotNull null
            val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
            if (delay <= 0L) return@mapNotNull null
            Triple(guid, profile, delay)
        }.groupBy { it.second.duplicateIdentity() }.values.map { duplicates ->
            duplicates.minWith(compareBy<Triple<String, ProfileItem, Long>>({ it.third }, { it.first }))
        }.sortedWith(compareBy<Triple<String, ProfileItem, Long>>({ it.third }, { it.first }))
            .take(HEALTHY_POOL_SIZE)
        if (candidates.isEmpty()) return

        val profiles = LinkedHashMap<String, ProfileItem>()
        val delays = LinkedHashMap<String, Long>()
        val orderedGuids = ArrayList<String>()
        candidates.forEach { (sourceGuid, profile, delay) ->
            val targetGuid = existingByIdentity[profile.duplicateIdentity()] ?: Utils.getUuid()
            profiles[targetGuid] = profile.copy(
                subscriptionId = HEALTHY_GROUP_ID,
                addedTime = if (targetGuid == sourceGuid) profile.addedTime else System.currentTimeMillis(),
            )
            delays[targetGuid] = delay
            orderedGuids += targetGuid
        }

        selectedExisting?.let { (guid, profile, delay) ->
            if (guid !in profiles) {
                if (profiles.size >= HEALTHY_POOL_SIZE) {
                    val removed = orderedGuids.removeAt(orderedGuids.lastIndex)
                    profiles.remove(removed)
                    delays.remove(removed)
                }
                profiles[guid] = profile
                delays[guid] = delay
                orderedGuids += guid
            }
        }

        if (profiles.isEmpty()) return
        if (MmkvManager.decodeSubscription(HEALTHY_GROUP_ID) == null) {
            MmkvManager.encodeSubscription(
                HEALTHY_GROUP_ID,
                SubscriptionItem(remarks = HEALTHY_GROUP_NAME, enabled = true),
            )
            SettingsChangeManager.makeSetupGroupTab()
        }
        MmkvManager.saveServerProfiles(
            profiles = profiles,
            rawConfigs = emptyMap(),
            subscriptionId = HEALTHY_GROUP_ID,
            append = false,
        )
        delays.forEach { (guid, delay) -> MmkvManager.encodeServerTestDelayMillis(guid, delay) }
        MmkvManager.encodeServerList(orderedGuids, HEALTHY_GROUP_ID)
    }

    internal fun isVerifiedGuid(guid: String): Boolean =
        guid in MmkvManager.decodeServerList(VERIFIED_GROUP_ID)

    internal suspend fun hasValidatedUnderlyingInternet(): Boolean = withContext(Dispatchers.IO) {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@withContext false
        manager.allNetworks.any { network ->
            val capabilities = manager.getNetworkCapabilities(network) ?: return@any false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    /**
     * Returns only qualified Verified candidates in failover order. The first five are picker
     * entries; the remainder are backups and must not be used until the picker is exhausted.
     */
    internal fun failoverCandidates(currentGuid: String): VerifiedFailoverCandidates {
        val ranked = readCurrentVerifiedCandidates()
            .map { it.ranked() }
            .filter { it.isQualified }
            .let(VerifiedRanking::sort)
            .map { it.guid }
        return VerifiedFailoverCandidates(
            picker = ranked.take(VerifiedFailoverPolicy.PICKER_SIZE).filter { it != currentGuid },
            backups = ranked.drop(VerifiedFailoverPolicy.PICKER_SIZE)
                .take(VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE - VerifiedFailoverPolicy.PICKER_SIZE)
                .filter { it != currentGuid },
        )
    }

    private fun readCurrentVerifiedCandidates(): List<VerifiedPoolCandidate> {
        return MmkvManager.decodeServerList(VERIFIED_GROUP_ID).distinct().mapNotNull { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            if (!isEligibleProfile(profile)) return@mapNotNull null
            val info = MmkvManager.decodeServerAffiliationInfo(guid) ?: return@mapNotNull null
            if (info.testDelayMillis <= 0L) return@mapNotNull null
            VerifiedPoolCandidate(
                sourceGuid = guid,
                targetGuid = guid,
                profile = profile,
                latencyMillis = info.testDelayMillis,
                previousSpeedMbps = info.downloadSpeedMbps,
                previousStability = info.downloadStability,
                previousTtfbMillis = info.downloadTtfbMillis,
                previousTestedAt = info.downloadTestedAt,
            )
        }
    }

    private fun readHealthyCandidates(excludedIdentities: Set<ProfileItem>): List<VerifiedPoolCandidate> {
        val seen = HashSet<ProfileItem>()
        return MmkvManager.decodeServerList(HEALTHY_GROUP_ID).distinct().mapNotNull { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            if (!isEligibleProfile(profile)) return@mapNotNull null
            val identity = profile.duplicateIdentity()
            if (identity in excludedIdentities || !seen.add(identity)) return@mapNotNull null
            val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
            if (delay <= 0L) return@mapNotNull null
            VerifiedPoolCandidate(
                sourceGuid = guid,
                targetGuid = Utils.getUuid(),
                profile = profile,
                latencyMillis = delay,
            )
        }.sortedWith(compareBy<VerifiedPoolCandidate>({ it.latencyMillis }, { it.sourceGuid }))
    }

    private fun isEligibleProfile(profile: ProfileItem): Boolean =
        profile.configType != EConfigType.CUSTOM && !profile.configType.isComplexType()

    private fun publish(
        candidates: List<VerifiedPoolCandidate>,
        attemptedGuids: Set<String>,
    ): Int {
        val currentGuids = MmkvManager.decodeServerList(VERIFIED_GROUP_ID).distinct()
        val selectedGuid = MmkvManager.getSelectServer()
        val selectedCandidate = selectedGuid
            ?.takeIf { it in currentGuids }
            ?.takeIf { guid -> candidates.none { it.targetGuid == guid } }
            ?.let { activeGuid ->
                val profile = MmkvManager.decodeServerConfig(activeGuid)
                val info = MmkvManager.decodeServerAffiliationInfo(activeGuid)
                profile?.let {
                    val invalidatePreviousQualification =
                        activeGuid in attemptedGuids || !isEligibleProfile(it)
                    VerifiedPoolCandidate(
                        sourceGuid = activeGuid,
                        targetGuid = activeGuid,
                        profile = it,
                        latencyMillis = info?.testDelayMillis ?: 0L,
                        previousSpeedMbps = if (invalidatePreviousQualification) 0.0 else info?.downloadSpeedMbps ?: 0.0,
                        previousStability = if (invalidatePreviousQualification) 0.0 else info?.downloadStability ?: 0.0,
                        previousTtfbMillis = if (invalidatePreviousQualification) 0L else info?.downloadTtfbMillis ?: 0L,
                        previousTestedAt = if (invalidatePreviousQualification) 0L else info?.downloadTestedAt ?: 0L,
                    )
                }
            }

        val qualified = VerifiedRanking.sort(candidates.map { it.ranked() })
            .mapNotNull { ranked -> candidates.firstOrNull { it.targetGuid == ranked.guid } }
        val qualifiedLimit = if (selectedCandidate != null) {
            VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE - 1
        } else {
            VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE
        }
        val ordered = qualified.take(qualifiedLimit).toMutableList()
        selectedCandidate?.let { ordered += it }
        if (ordered.isEmpty()) return 0

        if (MmkvManager.decodeSubscription(VERIFIED_GROUP_ID) == null) {
            MmkvManager.encodeSubscription(
                VERIFIED_GROUP_ID,
                SubscriptionItem(remarks = VERIFIED_GROUP_NAME, enabled = true),
            )
            SettingsChangeManager.makeSetupGroupTab()
        }

        val profiles = LinkedHashMap<String, ProfileItem>()
        ordered.forEach { item ->
            profiles[item.targetGuid] = item.profile.copy(
                subscriptionId = VERIFIED_GROUP_ID,
                addedTime = if (item.targetGuid == item.sourceGuid) item.profile.addedTime
                else System.currentTimeMillis(),
            )
        }

        MmkvManager.saveServerProfiles(
            profiles = profiles,
            rawConfigs = emptyMap(),
            subscriptionId = VERIFIED_GROUP_ID,
            append = false,
        )
        ordered.forEach { item ->
            item.result?.let { result ->
                MmkvManager.encodeServerDownloadResult(
                    guid = item.targetGuid,
                    speedMbps = result.speedMbps,
                    stability = result.stability,
                    ttfbMillis = result.averageTtfbMillis,
                    testedAt = result.testedAt,
                )
                MmkvManager.encodeServerTestDelayMillis(item.targetGuid, item.latencyMillis)
            }
        }
        MmkvManager.encodeServerList(ordered.map { it.targetGuid }.toMutableList(), VERIFIED_GROUP_ID)
        return ordered.count { it.result != null }
    }

    private companion object {
        const val HEALTHY_GROUP_ID = "healthy_pool_group"
        const val VERIFIED_GROUP_ID = "verified_pool_group"
        const val VERIFIED_GROUP_NAME = "Verified"
        const val HEALTHY_GROUP_NAME = "Healthy"
        const val HEALTHY_POOL_SIZE = 50
    }
}
