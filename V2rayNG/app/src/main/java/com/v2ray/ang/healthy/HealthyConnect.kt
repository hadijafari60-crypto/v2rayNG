package com.v2ray.ang.healthy

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.dto.ConnectionTestResult
import com.v2ray.ang.dto.RealPingResult
import com.v2ray.ang.dto.TestServiceMessage
import com.v2ray.ang.dto.TrafficStatsUiState
import com.v2ray.ang.dto.TrafficStatsUiStateStore
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.extension.serializable
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class HealthyStage {
    IDLE,
    UPDATING_SUBSCRIPTIONS,
    TESTING_HEALTHY,
    TESTING_SERVERS,
    DONE,
    FAILED,
    STOPPED,
}

/** Pure idempotency rule used when bootstrapping the Verified group. */
internal object VerifiedGroupBootstrapPolicy {
    fun shouldCreateGroup(groupAlreadyExists: Boolean): Boolean = !groupAlreadyExists
}

/** Candidate order is the same order exposed by the five-entry Verified picker. */
internal data class HealthyGuardCandidate(
    val guid: String,
    val remarks: String,
)

internal data class HealthyGuardSelection(
    val candidate: HealthyGuardCandidate,
    val isBackup: Boolean,
)

/** Pure guard decisions that prevent stale probes and unverified failover. */
internal object HealthyGuardPolicy {
    const val PICKER_SIZE = 5

    fun shouldApplyProbeResult(probedServerGuid: String?, selectedServerGuid: String?): Boolean =
        !probedServerGuid.isNullOrBlank() && probedServerGuid == selectedServerGuid

    /** A positive RTT proves the active server still responds, regardless of its latency. */
    fun isProbeFailure(rttMillis: Long): Boolean = rttMillis <= 0L

    fun shouldResetFailureSequence(previousServerGuid: String?, currentServerGuid: String?): Boolean =
        previousServerGuid != currentServerGuid

    fun shouldSwitch(
        hasValidatedUnderlyingInternet: Boolean?,
        confirmedFailures: Int,
        requiredFailures: Int,
    ): Boolean =
        hasValidatedUnderlyingInternet == true &&
            requiredFailures > 0 &&
            confirmedFailures >= requiredFailures

    fun shouldNotifyNoBackup(previousEventKey: String?, currentEventKey: String): Boolean =
        currentEventKey.isNotBlank() && previousEventKey != currentEventKey

    fun selectNext(
        currentGuid: String?,
        orderedCandidates: List<HealthyGuardCandidate>,
        unavailableGuids: Set<String>,
    ): HealthyGuardSelection? {
        val picker = orderedCandidates.take(PICKER_SIZE)
        val primary = picker.firstOrNull {
            it.guid != currentGuid && it.guid !in unavailableGuids
        }
        if (primary != null) return HealthyGuardSelection(primary, isBackup = false)

        val backup = orderedCandidates.drop(PICKER_SIZE).firstOrNull {
            it.guid != currentGuid && it.guid !in unavailableGuids
        } ?: return null
        return HealthyGuardSelection(backup, isBackup = true)
    }
}

/**
 * [selecting] is true from the Connect press until the VPN is up (or the attempt is cancelled).
 * [stage] describes the background pool maintenance, which is independent of [selecting].
 * [liveDelayMillis] is the latest measured delay of the connected server (0 when unknown).
 * [lastRefreshAt] is when the Healthy group was last fully tested and sorted (0 = never).
 * [notice] is a short message about what the connection guard did.
 */
data class VerifiedDownloadState(
    val running: Boolean = false,
    val testedCount: Int = 0,
    val totalCount: Int = 0,
    val currentServer: String = "",
    val message: String? = null,
    val comparisonSingleMbps: Double? = null,
    val comparisonParallelMbps: Double? = null,
    val comparisonSingleDurationMillis: Long? = null,
    val comparisonParallelDurationMillis: Long? = null,
)

data class AutomaticDeepTestState(
    val running: Boolean = false,
    val completed: Boolean = false,
    val candidateCount: Int = 0,
    val testedCount: Int = 0,
    val qualifiedCount: Int = 0,
    val admittedCount: Int = 0,
    val failedCount: Int = 0,
    val currentServers: List<String> = emptyList(),
    val latestFailure: String? = null,
)

data class HealthyState(
    val stage: HealthyStage = HealthyStage.IDLE,
    val selecting: Boolean = false,
    val testedCount: Int = 0,
    val totalCount: Int = 0,
    val poolCount: Int = 0,
    val error: String? = null,
    val liveDelayMillis: Long = 0,
    val lastRefreshAt: Long = 0,
    val notice: String? = null,
)

/**
 * Connect flow of the home screen.
 *
 * The Connect button only connects; updating and testing is a separate process that Connect starts
 * when it is needed and that has its own start/stop control:
 *
 * - No Healthy group, or not refreshed within the last hour: Connect starts the full process
 *   (update subscriptions, speed-test, build the group) and connects to the first suitable server.
 * - Fresh Healthy group: Connect only speed-tests the Healthy servers and connects to the first
 *   suitable one; the group is retested and sorted in the background.
 * - Every hour the Healthy group is retested and sorted again while the app process is alive.
 * - Pressing the button while connected disconnects; background work keeps running.
 * - While connected, the server is probed regularly. If it is slow or unreachable (and the phone
 *   itself has internet), the connection moves to the next best server of the Healthy group.
 *
 * Everything here lives in the UI process and uses only existing app services: the subscription
 * updater, the core test service and the profile storage. The object owns its own scope, so
 * the process is not cancelled by VPN stop or by pressing the button again.
 *
 * The core test service is shared with the rest of the app, and other screens may cancel it
 * (a manual test, or the main screen being closed). A cancelled or stalled batch is therefore
 * resumed with only the servers that have no result yet.
 */
object HealthyConnect {
    const val HEALTHY_GROUP_ID = "healthy_pool_group"
    const val HEALTHY_GROUP_NAME = "Healthy"
    const val VERIFIED_GROUP_ID = "verified_pool_group"
    const val VERIFIED_GROUP_NAME = "Verified"
    const val VERIFIED_PENDING_PREFIX = "__verified_pending__:"
    const val POOL_SIZE = 50
    const val AUTOMATIC_DEEP_TEST_MAX_ATTEMPTS = VerifiedDownloadRunPolicy.AUTOMATIC_MAX_ATTEMPTS

    private const val VERIFIED_CANDIDATE_LIMIT = VerifiedDownloadRunPolicy.AUTOMATIC_MAX_ATTEMPTS
    private const val VERIFIED_POOL_SIZE = VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE
    private const val VERIFIED_DOWNLOAD_CANDIDATE_LIMIT = VerifiedDownloadRunPolicy.MANUAL_MAX_ATTEMPTS
    /** Daemon -> UI traffic snapshot. Chosen to stay clear of the upstream MSG_* values. */
    const val MSG_TRAFFIC_STATS_UPDATE = 9

    const val ERROR_NO_SERVER = "NO_SERVER"
    const val ERROR_NO_HEALTHY = "NO_HEALTHY_SERVERS"
    const val ERROR_NEEDS_UI = "NEEDS_VPN_PERMISSION"

    private const val KEY_LAST_REFRESH = "healthy_last_refresh_at"

    private const val EARLY_RESULTS = 3
    private const val EARLY_GRACE_MS = 6_000L
    private const val HEALTHY_GRACE_MS = 1_500L
    private const val UPDATE_TIMEOUT_MS = 90_000L
    private const val BATCH_TIMEOUT_MS = 20 * 60_000L
    private const val IDLE_TIMEOUT_MS = 120_000L
    private const val MAX_BATCH_RESENDS = 6
    private const val RESEND_DELAY_MS = 2_000L
    private const val START_WAIT_MS = 25_000L
    private const val POOL_SYNC_INTERVAL_MS = 4_000L

    // Connection guard.
    // Let the VPN tunnel and routes settle before the first active-server probe.
    private const val GUARD_FIRST_DELAY_MS = 60_000L
    private const val GUARD_INTERVAL_MS = 20_000L
    private const val GUARD_RETRY_MS = 20_000L
    private const val GUARD_AFTER_SWITCH_MS = 30_000L
    private const val PROBE_TIMEOUT_MS = 15_000L
    private const val CONFIRM_FAILURES = 2
    private const val BAD_SERVER_MS = 10 * 60_000L

    private enum class BatchOutcome { FINISHED, CANCELLED, STALLED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val poolMutex = Mutex()

    private lateinit var app: Application

    @Volatile
    private var attached = false

    private val _state = MutableStateFlow(HealthyState())
    val state: StateFlow<HealthyState> = _state.asStateFlow()

    /** Bumped when groups/servers changed in storage and the lists should reload. */
    private val _refreshTick = MutableStateFlow(0)
    val refreshTick: StateFlow<Int> = _refreshTick.asStateFlow()

    /** Bumped when the selected server was changed by this flow. */
    private val _selectionTick = MutableStateFlow(0)
    val selectionTick: StateFlow<Int> = _selectionTick.asStateFlow()

    /** The Activity collects this to start the VPN (it owns the VPN permission dialog). */
    private val _connectRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val connectRequests: SharedFlow<Unit> = _connectRequests.asSharedFlow()

    private val _running = MutableStateFlow(false)

    /** Fresh results of the current run (positive = ok, negative = failed). */
    private val results = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val maintenanceActive = MutableStateFlow(false)
    private val _verifiedDownloadState = MutableStateFlow(VerifiedDownloadState())
    val verifiedDownloadState: StateFlow<VerifiedDownloadState> = _verifiedDownloadState.asStateFlow()
    private val _automaticDeepTestState = MutableStateFlow(AutomaticDeepTestState())
    val automaticDeepTestState: StateFlow<AutomaticDeepTestState> = _automaticDeepTestState.asStateFlow()
    private val verifiedDownloadActive = AtomicBoolean(false)
    @Volatile private var automaticDeepCandidateChannel: SendChannel<String>? = null
    private var verifiedDownloadJob: Job? = null
    private val healthyTestsDone = MutableStateFlow(true)

    @Volatile
    private var maintenanceHealthy: Set<String> = emptySet()
    private var selectionJob: Job? = null
    private var maintenanceJob: Job? = null
    private var guardJob: Job? = null
    private var autoRefreshJob: Job? = null
    private var selectionGen = 0L

    @Volatile
    private var switching = false

    /** Last exhausted-pool event already surfaced; cleared when the active server recovers. */
    private var lastNoBackupEventKey: String? = null
    private val poolSyncPending = AtomicBoolean(false)

    private val profileCache = ConcurrentHashMap<String, ProfileItem>()

    /** Endpoints that failed recently, by connection identity, with the time the mark expires. */
    private val badUntil = ConcurrentHashMap<ProfileItem, Long>()

    private val myRequests: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Completes with true when the request was cancelled, false when it finished normally. */
    private val pendingBatches = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val delayWaiters = ConcurrentHashMap<String, CompletableDeferred<Long>>()
    /** True while a background update/test/fill run is active. */
    fun isBusy(): Boolean = maintenanceActive.value

    /**
     * Starts a one-off single-versus-parallel diagnostic for the supplied Verified candidate.
     * It shares the download operation lock but never changes pool membership or metrics.
     */
    fun startVerifiedDownloadComparisonTest(guid: String): Boolean {
        synchronized(lock) {
            if (!attached || switching || maintenanceActive.value || maintenanceJob?.isActive == true ||
                selectionJob?.isActive == true || !verifiedDownloadActive.compareAndSet(false, true)
            ) {
                _verifiedDownloadState.update {
                    it.copy(message = app.getString(R.string.healthy_verified_wait_for_idle))
                }
                return false
            }
        }

        verifiedDownloadJob = scope.launch {
            try {
                if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(
                        withContext(Dispatchers.IO) { hasUnderlyingInternet() },
                    )
                ) {
                    throw IllegalStateException("Underlying internet is not validated")
                }
                val profile = withContext(Dispatchers.IO) {
                    MmkvManager.decodeServerConfig(guid)
                } ?: throw IllegalArgumentException("Verified candidate not found")
                _verifiedDownloadState.value = VerifiedDownloadState(
                    running = true,
                    totalCount = 1,
                    currentServer = profile.remarks,
                )
                val result = VerifiedDownloadWorker(app).compareStrategies(guid)
                    ?: throw IllegalStateException("Diagnostic comparison returned no result")
                LogUtil.i(
                    AppConfig.TAG,
                    "HealthyConnect: comparison complete for $guid; " +
                        "single=${result.singleConnectionMbps}Mbps " +
                        "parallel=${result.parallelConnectionsMbps}Mbps",
                )
                _verifiedDownloadState.update {
                    it.copy(
                        running = false,
                        testedCount = 1,
                        currentServer = "",
                        message = app.getString(R.string.healthy_compare_completed),
                        comparisonSingleMbps = result.singleConnectionMbps,
                        comparisonParallelMbps = result.parallelConnectionsMbps,
                        comparisonSingleDurationMillis = result.singleDurationMillis,
                        comparisonParallelDurationMillis = result.parallelDurationMillis,
                    )
                }
            } catch (e: CancellationException) {
                _verifiedDownloadState.update {
                    it.copy(
                        running = false,
                        currentServer = "",
                        message = app.getString(R.string.healthy_verified_manual_cancelled),
                    )
                }
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: diagnostic comparison failed", e)
                _verifiedDownloadState.update {
                    it.copy(
                        running = false,
                        currentServer = "",
                        message = app.getString(R.string.healthy_verified_manual_failed),
                    )
                }
            } finally {
                verifiedDownloadActive.set(false)
            }
        }
        return true
    }

    /**
     * Manually starts Deep Test discovery from Healthy when no qualified Verified server is available.
     * Only candidates that pass the existing download qualification can enter Verified.
     */
    fun startHealthyDeepTest(): Boolean = synchronized(lock) {
        startBackgroundVerifiedRefillLocked(manualTrigger = true)
    }

    /**
     * Runs the optional throughput check only after Verified already contains published candidates.
     * It is never called by maintenance or the hourly refresh loop.
     */
    fun startVerifiedDownloadTest(): Boolean {
        synchronized(lock) {
            if (!attached || switching || maintenanceActive.value || maintenanceJob?.isActive == true ||
                selectionJob?.isActive == true || !verifiedDownloadActive.compareAndSet(false, true)
            ) {
                _verifiedDownloadState.update {
                    it.copy(message = app.getString(R.string.healthy_verified_wait_for_idle))
                }
                return false
            }
        }

        verifiedDownloadJob = scope.launch {
            var refillNeeded = false
            try {
                if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(
                        withContext(Dispatchers.IO) { hasUnderlyingInternet() },
                    )
                ) {
                    throw IllegalStateException("Underlying internet is not validated")
                }
                val candidates = withContext(Dispatchers.IO) {
                    MmkvManager.decodeServerList(VERIFIED_GROUP_ID)
                        .mapNotNull { guid ->
                            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
                            if (profile.configType == com.v2ray.ang.enums.EConfigType.CUSTOM ||
                                profile.configType.isComplexType()
                            ) return@mapNotNull null
                            val info = MmkvManager.decodeServerAffiliationInfo(guid)
                                ?: return@mapNotNull null
                            if (info.testDelayMillis <= 0L || info.downloadTestedAt <= 0L ||
                                !VerifiedDownloadQualification.isQualified(
                                    info.downloadSpeedMbps,
                                    info.downloadStability,
                                )
                            ) return@mapNotNull null
                            VerifiedCandidate(guid, profile, info.testDelayMillis)
                        }
                        .sortedWith(compareBy<VerifiedCandidate>({ it.delayMillis }, { it.guid }))
                        .take(VERIFIED_DOWNLOAD_CANDIDATE_LIMIT)
                }

                if (!VerifiedDownloadRunPolicy.shouldPublishManualResults(candidates.size)) {
                    _verifiedDownloadState.value = VerifiedDownloadState(
                        message = app.getString(R.string.healthy_verified_manual_no_candidates),
                    )
                    return@launch
                }

                _verifiedDownloadState.value = VerifiedDownloadState(
                    running = true,
                    totalCount = candidates.size,
                )
                val worker = VerifiedDownloadWorker(app)
                val qualified = ArrayList<QualifiedVerifiedCandidate>(VerifiedDownloadRunPolicy.MANUAL_SUCCESS_TARGET)
                var networkFailureCount = 0

                for ((index, candidate) in candidates.withIndex()) {
                    if (!kotlin.coroutines.coroutineContext.isActive) throw CancellationException()
                    _verifiedDownloadState.update {
                        it.copy(
                            running = true,
                            currentServer = candidate.profile.remarks,
                        )
                    }
                    try {
                        val result = worker.test(candidate.guid)
                        if (result != null) {
                            qualified += QualifiedVerifiedCandidate(candidate, result)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: java.io.IOException) {
                        if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(
                                withContext(Dispatchers.IO) { hasUnderlyingInternet() },
                            )
                        ) {
                            throw IllegalStateException(
                                "Underlying internet was lost during the manual Verified test",
                                e,
                            )
                        }
                        networkFailureCount++
                        LogUtil.w(
                            AppConfig.TAG,
                            "HealthyConnect: manual download candidate failed for ${candidate.guid}: ${e.message}",
                        )
                    }
                    _verifiedDownloadState.update {
                        it.copy(testedCount = index + 1, currentServer = "")
                    }
                    if (VerifiedDownloadRunPolicy.shouldStopManual(qualified.size, index + 1)) break
                }

                if (!VerifiedDownloadRunPolicy.shouldPublishManualResults(candidates.size, networkFailureCount)) {
                    _verifiedDownloadState.update {
                        it.copy(
                            running = false,
                            currentServer = "",
                            message = app.getString(R.string.healthy_verified_manual_failed),
                        )
                    }
                    return@launch
                }

                withContext(Dispatchers.IO) {
                    if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(hasUnderlyingInternet())) {
                        throw IllegalStateException(
                            "Underlying internet was lost before manual Verified results could be published",
                        )
                    }
                    publishManualVerifiedPool(qualified)
                }
                refillNeeded = qualified.size < VerifiedDownloadRunPolicy.MANUAL_SUCCESS_TARGET
                _verifiedDownloadState.update {
                    it.copy(
                        running = false,
                        currentServer = "",
                        message = if (refillNeeded) {
                            app.getString(R.string.healthy_verified_manual_finished_refill, qualified.size)
                        } else {
                            app.getString(R.string.healthy_verified_manual_finished, qualified.size)
                        },
                    )
                }
            } catch (e: CancellationException) {
                _verifiedDownloadState.update {
                    it.copy(running = false, currentServer = "", message = app.getString(R.string.healthy_verified_manual_cancelled))
                }
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: manual download test failed", e)
                _verifiedDownloadState.update {
                    it.copy(running = false, currentServer = "", message = app.getString(R.string.healthy_verified_manual_failed))
                }
            } finally {
                if (refillNeeded) {
                    // Hand off the operation slot atomically so selection or maintenance cannot
                    // start between the manual test and its required background refill.
                    synchronized(lock) {
                        verifiedDownloadActive.set(false)
                        startBackgroundVerifiedRefillLocked()
                    }
                } else {
                    verifiedDownloadActive.set(false)
                }
            }
        }
        return true
    }

    /** Publishes only the manually re-qualified entries after the complete manual run succeeds. */
    private fun publishManualVerifiedPool(qualified: List<QualifiedVerifiedCandidate>) {
        val current = MmkvManager.decodeServerList(VERIFIED_GROUP_ID)
        val selected = MmkvManager.getSelectServer()
        val qualifiedGuids = qualified.mapTo(HashSet()) { it.candidate.guid }
        val profiles = LinkedHashMap<String, ProfileItem>()

        qualified.forEach { item ->
            profiles[item.candidate.guid] = item.candidate.profile.copy(
                subscriptionId = VERIFIED_GROUP_ID,
            )
            MmkvManager.encodeServerDownloadResult(
                guid = item.candidate.guid,
                speedMbps = item.result.speedMbps,
                stability = item.result.stability,
                ttfbMillis = item.result.averageTtfbMillis,
                testedAt = item.result.testedAt,
            )
            MmkvManager.encodeServerTestDelayMillis(
                item.candidate.guid,
                item.candidate.delayMillis,
            )
        }

        val selectedStale = selected != null && selected in current && selected !in qualifiedGuids
        if (profiles.isNotEmpty()) {
            MmkvManager.saveServerProfiles(
                profiles = profiles,
                rawConfigs = emptyMap(),
                subscriptionId = VERIFIED_GROUP_ID,
                append = false,
                preserveCurrentSelection = selectedStale,
            )
        } else if (selectedStale) {
            // Keep the selected profile payload while removing it from the eligible Verified list.
            MmkvManager.removeServers(current.filterNot { it == selected }, VERIFIED_GROUP_ID)
            MmkvManager.encodeServerList(mutableListOf(), VERIFIED_GROUP_ID)
        } else {
            MmkvManager.removeServers(current, VERIFIED_GROUP_ID)
        }
        _refreshTick.update { it + 1 }
    }

    /** Runs the automatic Healthy refill as a distinct operation after a short manual result. */
    /** Caller holds [lock] to make the manual-to-refill ownership handoff atomic. */
    private fun startBackgroundVerifiedRefillLocked(manualTrigger: Boolean = false): Boolean {
        if (!attached || switching || maintenanceActive.value || maintenanceJob?.isActive == true ||
            selectionJob?.isActive == true ||
            !verifiedDownloadActive.compareAndSet(false, true)
        ) {
            if (manualTrigger) {
                _verifiedDownloadState.update {
                    it.copy(message = app.getString(R.string.healthy_verified_wait_for_idle))
                }
            }
            return false
        }

        verifiedDownloadJob = scope.launch {
            _verifiedDownloadState.value = VerifiedDownloadState(running = true)
            try {
                val completed = refreshVerifiedPool()
                val completedState = _verifiedDownloadState.value
                val qualifiedCount = withContext(Dispatchers.IO) { qualifiedVerifiedCount() }
                val resultMessage = when {
                    !completed -> R.string.healthy_verified_refill_failed
                    manualTrigger && completedState.totalCount == 0 ->
                        R.string.healthy_verified_discovery_no_candidates
                    manualTrigger && qualifiedCount == 0 ->
                        R.string.healthy_verified_discovery_no_qualified
                    manualTrigger -> R.string.healthy_verified_discovery_finished
                    else -> R.string.healthy_verified_refill_finished
                }
                _verifiedDownloadState.update {
                    it.copy(running = false, currentServer = "", message = app.getString(resultMessage))
                }
            } catch (e: CancellationException) {
                _verifiedDownloadState.update {
                    it.copy(running = false, currentServer = "", message = app.getString(R.string.healthy_verified_refill_cancelled))
                }
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: background Verified refill failed", e)
                _verifiedDownloadState.update {
                    it.copy(running = false, currentServer = "", message = app.getString(R.string.healthy_verified_refill_failed))
                }
            } finally {
                verifiedDownloadActive.set(false)
            }
        }
        return true
    }

    fun cancelVerifiedDownloadTest() {
        verifiedDownloadJob?.cancel()
    }

    private fun sortVerifiedByDownloadResults() {
        val current = MmkvManager.decodeServerList(VERIFIED_GROUP_ID)
        val ranked = current.map { guid ->
            val info = MmkvManager.decodeServerAffiliationInfo(guid)
            VerifiedRankedServer(
                guid = guid,
                averageSpeedMbps = info?.downloadSpeedMbps ?: 0.0,
                stability = info?.downloadStability ?: 0.0,
                ttfbMillis = info?.downloadTtfbMillis ?: Long.MAX_VALUE,
                delayMillis = info?.testDelayMillis ?: Long.MAX_VALUE,
                testedAt = info?.downloadTestedAt ?: 0L,
            )
        }
        val sorted = VerifiedRanking.sort(ranked).map { it.guid }
        if (sorted != current) MmkvManager.encodeServerList(sorted.toMutableList(), VERIFIED_GROUP_ID)
        _refreshTick.update { it + 1 }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val message = intent ?: return
            val requestId = message.getStringExtra(MessageHelper.EXTRA_REQUEST_ID).orEmpty()
            when (message.getIntExtra("key", 0)) {
                AppConfig.MSG_STATE_RUNNING,
                AppConfig.MSG_STATE_START_SUCCESS -> {
                    _running.value = true
                    startGuardIfNeeded()
                }

                AppConfig.MSG_STATE_NOT_RUNNING,
                AppConfig.MSG_STATE_STOP_SUCCESS,
                AppConfig.MSG_STATE_START_FAILURE -> {
                    _running.value = false
                    _state.update { it.copy(liveDelayMillis = 0) }
                }

                MSG_TRAFFIC_STATS_UPDATE -> message
                    .serializable<TrafficStatsUiState>("content")
                    ?.let(TrafficStatsUiStateStore::update)

                AppConfig.MSG_MEASURE_DELAY_RESULT -> {
                    message.serializable<ConnectionTestResult>("content")?.let {
                        delayWaiters.remove(requestId)?.complete(it.delayMillis)
                    }
                }

                AppConfig.MSG_MEASURE_DELAY_CANCEL -> delayWaiters.remove(requestId)?.complete(-1L)

                AppConfig.MSG_MEASURE_CONFIG_SUCCESS -> {
                    if (requestId in myRequests) {
                        message.serializable<RealPingResult>("content")?.let {
                            record(it.guid, it.delayMillis)
                        }
                    }
                }

                AppConfig.MSG_MEASURE_CONFIG_FINISH -> pendingBatches.remove(requestId)?.complete(false)
                AppConfig.MSG_MEASURE_CONFIG_CANCEL -> pendingBatches.remove(requestId)?.complete(true)
            }
        }
    }

    /** Call once from the main Activity. Safe to call repeatedly. */
    fun attach(application: Application) {
        synchronized(lock) {
            if (attached) return
            app = application
            try {
                ContextCompat.registerReceiver(
                    app,
                    receiver,
                    IntentFilter(AppConfig.BROADCAST_ACTION_ACTIVITY),
                    Utils.receiverFlags()
                )
                attached = true
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: receiver registration failed", e)
                return
            }
        }
        val last = MmkvManager.decodeSettingsLong(KEY_LAST_REFRESH, 0L)
        _state.update { it.copy(lastRefreshAt = last) }
        // Asks the daemon to report its current running state.
        MessageHelper.sendMsg2Service(app, AppConfig.MSG_REGISTER_CLIENT, "")
        startAutoRefresh()
    }

    /**
     * The main button of the home screen.
     *
     * @param isRunning whether the VPN is up right now (from the UI state).
     */
    fun onMainButton(isRunning: Boolean) {
        if (!attached) return
        _running.value = isRunning
        when {
            isRunning -> {
                // Disconnect only; background maintenance keeps going.
                cancelSelection()
                LauncherManager.stopService(app)
            }

            _state.value.selecting -> cancelSelection()
            else -> startSelection()
        }
    }

    /** Starts the full update/test/sort process (the small button under Connect). */
    fun startMaintenance() {
        if (!attached || maintenanceActive.value || verifiedDownloadActive.get()) return
        scope.launch {
            val healthy = withContext(Dispatchers.IO) { MmkvManager.decodeServerList(HEALTHY_GROUP_ID).toList() }
            ensureMaintenance(healthy, full = true)
        }
    }

    /**
     * Stops the update/test process. What was found so far is kept: the Healthy group is brought up
     * to date with the results that exist.
     */
    fun stopMaintenance() {
        if (!attached) return
        val job = synchronized(lock) { maintenanceJob }
        if (job?.isActive != true) return
        job.cancel()
        // Stops the shared test service; the paused batch is not resumed because the job is gone.
        MessageHelper.sendMsg2TestService(app, TestServiceMessage(key = AppConfig.MSG_MEASURE_CONFIG_CANCEL))
        scope.launch {
            try {
                val count = syncPool()
                if (!maintenanceActive.value) {
                    _state.update { it.copy(stage = HealthyStage.STOPPED, poolCount = count) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: sync after stop failed", e)
            }
        }
    }

    // ---------- selection (connect) ----------

    private fun currentGen(): Long = synchronized(lock) { selectionGen }

    private fun cancelSelection() {
        synchronized(lock) { selectionGen++ }
        selectionJob?.cancel()
        selectionJob = null
        _state.update { it.copy(selecting = false) }
    }

    private fun startSelection() {
        val gen = synchronized(lock) {
            if (switching || verifiedDownloadActive.get()) return
            ++selectionGen
        }
        selectionJob?.cancel()
        selectionJob = scope.launch {
            val mayStart = synchronized(lock) {
                if (switching || gen != selectionGen) {
                    false
                } else {
                    _state.update { it.copy(selecting = true, error = null, notice = null) }
                    true
                }
            }
            if (!mayStart) return@launch
            try {
                val healthy = withContext(Dispatchers.IO) {
                    MmkvManager.decodeServerList(HEALTHY_GROUP_ID).toList()
                }
                // Full process only when there is no usable group or it has not been refreshed lately.
                val full = healthy.isEmpty() || RefreshPolicy.isStale(_state.value.lastRefreshAt, System.currentTimeMillis())
                ensureMaintenance(healthy, full)
                val healthySet = maintenanceHealthy

                var target: String? = null
                if (healthySet.isNotEmpty()) {
                    target = awaitFirstSuitable(healthySet)
                }
                // Nothing in the group worked: the process escalates to the full run, wait for it.
                if (target == null) target = awaitEarlyBest()

                if (gen != currentGen()) return@launch
                if (target != null) {
                    connectTo(target)
                } else {
                    _state.update { it.copy(error = ERROR_NO_SERVER) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: selection failed", e)
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            } finally {
                if (gen == currentGen()) _state.update { it.copy(selecting = false) }
            }
        }
    }

    private fun profileOf(guid: String): ProfileItem? =
        profileCache[guid] ?: MmkvManager.decodeServerConfig(guid)

    private fun isBad(guid: String): Boolean {
        if (badUntil.isEmpty()) return false
        val identity = profileOf(guid)?.duplicateIdentity() ?: return false
        val until = badUntil[identity] ?: return false
        if (until <= System.currentTimeMillis()) {
            badUntil.remove(identity)
            return false
        }
        return true
    }

    private fun markBad(guid: String) {
        val identity = profileOf(guid)?.duplicateIdentity() ?: return
        badUntil[identity] = System.currentTimeMillis() + BAD_SERVER_MS
    }

    private fun positives(map: Map<String, Long>, only: Set<String>?): Map<String, Long> =
        map.filter { (guid, delay) ->
            delay > 0L && (only == null || guid in only) && !isBad(guid)
        }

    private fun bestGuid(only: Set<String>? = null): String? =
        positives(results.value, only).entries
            .sortedWith(compareBy<Map.Entry<String, Long>>({ it.value }, { it.key }))
            .firstOrNull()?.key

    /**
     * The first suitable Healthy server: waits for the first working result (not for all servers),
     * gives a very short moment for a few more, and returns the best of them. Null when the Healthy
     * servers have all been tested and none worked.
     */
    private suspend fun awaitFirstSuitable(only: Set<String>): String? {
        val first = combine(results, healthyTestsDone) { map, done -> map to done }
            .first { (map, done) -> positives(map, only).isNotEmpty() || done }
        if (positives(first.first, only).isEmpty()) return null
        withTimeoutOrNull(HEALTHY_GRACE_MS) {
            combine(results, healthyTestsDone) { map, done ->
                positives(map, only).size >= EARLY_RESULTS || done
            }.first { it }
        }
        return bestGuid(only)
    }

    /** Waits for a few successful probes (or the end of the run) and returns the best so far. */
    private suspend fun awaitEarlyBest(): String? {
        val firstReady = combine(results, maintenanceActive) { map, active -> map to active }
            .first { (map, active) -> positives(map, null).isNotEmpty() || !active }
        if (positives(firstReady.first, null).isEmpty()) return null
        withTimeoutOrNull(EARLY_GRACE_MS) {
            combine(results, maintenanceActive) { map, active ->
                positives(map, null).size >= EARLY_RESULTS || !active
            }.first { it }
        }
        return bestGuid()
    }

    private suspend fun connectTo(guid: String) {
        withContext(Dispatchers.IO) { MmkvManager.setSelectServer(guid) }
        _selectionTick.update { it + 1 }
        requestStart()
        // Keep the button in the "connecting" state until the VPN reports it is up.
        withTimeoutOrNull(START_WAIT_MS) { _running.first { it } }
    }

    private fun requestStart() {
        if (_connectRequests.subscriptionCount.value > 0) {
            _connectRequests.tryEmit(Unit)
            return
        }
        // No screen is listening: start directly if no permission dialog is needed.
        val needsPermission = SettingsManager.isVpnMode() && VpnService.prepare(app) != null
        if (needsPermission) {
            _state.update { it.copy(error = ERROR_NEEDS_UI) }
            return
        }
        LauncherManager.restartServiceOrStart(app) { LauncherManager.startService(app) }
    }

    // ---------- connection guard ----------

    private fun startGuardIfNeeded() {
        synchronized(lock) {
            if (guardJob?.isActive == true) return
            guardJob = scope.launch { runGuard() }
        }
    }

    private suspend fun runGuard() {
        var failures = 0
        var failureServerGuid: String? = null
        delay(GUARD_FIRST_DELAY_MS)
        while (_running.value) {
            if (_state.value.selecting || switching || maintenanceActive.value || verifiedDownloadActive.get()) {
                delay(GUARD_INTERVAL_MS)
                continue
            }
            val probedServerGuid = withContext(Dispatchers.IO) { MmkvManager.getSelectServer() }
            if (probedServerGuid.isNullOrBlank()) {
                failures = 0
                failureServerGuid = null
                delay(GUARD_INTERVAL_MS)
                continue
            }
            if (HealthyGuardPolicy.shouldResetFailureSequence(failureServerGuid, probedServerGuid)) {
                failures = 0
                failureServerGuid = probedServerGuid
            }
            val rtt = probeCurrent()
            val selectedServerGuid = withContext(Dispatchers.IO) { MmkvManager.getSelectServer() }
            if (!HealthyGuardPolicy.shouldApplyProbeResult(probedServerGuid, selectedServerGuid) ||
                _state.value.selecting || switching || maintenanceActive.value || verifiedDownloadActive.get()
            ) {
                failures = 0
                failureServerGuid = null
                delay(GUARD_INTERVAL_MS)
                continue
            }
            _state.update { it.copy(liveDelayMillis = if (rtt > 0L) rtt else 0L) }
            if (!HealthyGuardPolicy.isProbeFailure(rtt)) {
                failures = 0
                failureServerGuid = null
                lastNoBackupEventKey = null
                delay(GUARD_INTERVAL_MS)
                continue
            }

            failures++
            if (failures < CONFIRM_FAILURES) {
                delay(GUARD_RETRY_MS)
                continue
            }
            val confirmedFailures = failures
            failures = 0

            // A confirmed server failure plus validated underlying internet permits immediate failover.
            // A minimum switch gap must never postpone recovery from a confirmed outage.
            if (!HealthyGuardPolicy.shouldSwitch(
                    hasUnderlyingInternet(),
                    confirmedFailures,
                    CONFIRM_FAILURES,
                )
            ) {
                delay(GUARD_INTERVAL_MS)
                continue
            }
            switchToNext(probedServerGuid)
            delay(GUARD_AFTER_SWITCH_MS)
        }
        _state.update { it.copy(liveDelayMillis = 0) }
    }

    /** Measures the delay of the running server through the core. Returns -1 on failure. */
    private suspend fun probeCurrent(): Long {
        val id = UUID.randomUUID().toString()
        val waiter = CompletableDeferred<Long>()
        delayWaiters[id] = waiter
        try {
            MessageHelper.sendMsg2ServiceForResult(app, AppConfig.MSG_MEASURE_DELAY, id) { handled ->
                if (!handled) waiter.complete(-1L)
            }
            return withTimeoutOrNull(PROBE_TIMEOUT_MS) { waiter.await() } ?: -1L
        } finally {
            delayWaiters.remove(id)
        }
    }

    /** True when a non-VPN network with validated internet exists (the VPN itself does not count). */
    @Suppress("DEPRECATION")
    private fun hasUnderlyingInternet(): Boolean? {
        return try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.allNetworks.any { network ->
                val caps = cm.getNetworkCapabilities(network) ?: return@any false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                        !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "HealthyConnect: internet check failed", e)
            null
        }
    }

    private suspend fun switchToNext(expectedCurrentGuid: String) {
        val acquired = synchronized(lock) {
            if (switching || _state.value.selecting || selectionJob?.isActive == true ||
                maintenanceActive.value || maintenanceJob?.isActive == true || verifiedDownloadActive.get()
            ) {
                false
            } else {
                switching = true
                true
            }
        }
        if (!acquired) return
        try {
            val current = withContext(Dispatchers.IO) { MmkvManager.getSelectServer() }
            if (!HealthyGuardPolicy.shouldApplyProbeResult(expectedCurrentGuid, current) ||
                _state.value.selecting || maintenanceActive.value || verifiedDownloadActive.get()
            ) return

            markBad(expectedCurrentGuid)
            val next = withContext(Dispatchers.IO) { nextVerifiedServer(expectedCurrentGuid) }
            if (next != null) {
                val selected = withContext(Dispatchers.IO) {
                    if (MmkvManager.getSelectServer() != expectedCurrentGuid) {
                        false
                    } else {
                        MmkvManager.setSelectServer(next.candidate.guid)
                        true
                    }
                }
                if (!selected) return

                _selectionTick.update { it + 1 }
                val notice = if (next.isBackup) {
                    app.getString(
                        R.string.healthy_guard_using_backup,
                        next.candidate.remarks.ifBlank { next.candidate.guid },
                    )
                } else {
                    "Switched to ${next.candidate.remarks.ifBlank { "the next server" }}"
                }
                _state.update { it.copy(notice = notice) }
                LauncherManager.restartService(app)
            } else {
                val eventKey = withContext(Dispatchers.IO) {
                    noBackupEventKey(expectedCurrentGuid)
                }
                if (HealthyGuardPolicy.shouldNotifyNoBackup(lastNoBackupEventKey, eventKey)) {
                    lastNoBackupEventKey = eventKey
                    _state.update { it.copy(notice = app.getString(R.string.healthy_guard_no_backup)) }
                }
            }
        } finally {
            synchronized(lock) {
                switching = false
            }
        }
    }

    /**
     * Identifies one exhausted-pool episode by selected server, ordered pool membership, and
     * currently unavailable entries. The key changes when the pool or its recovery state changes.
     */
    private fun noBackupEventKey(currentGuid: String): String {
        val pool = MmkvManager.decodeServerList(VERIFIED_GROUP_ID)
        val unavailable = pool.filter(::isBad).sorted()
        return currentGuid + "|" + pool.joinToString(",") + "|" + unavailable.joinToString(",")
    }

    /** Returns qualified Verified entries in exactly the ordering used by the server picker. */
    private fun nextVerifiedServer(current: String?): HealthyGuardSelection? {
        val candidates = MmkvManager.decodeServerList(VERIFIED_GROUP_ID)
            .mapNotNull { guid ->
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
                if (profile.configType == com.v2ray.ang.enums.EConfigType.CUSTOM ||
                    profile.configType.isComplexType() ||
                    profile.description?.startsWith(VERIFIED_PENDING_PREFIX) == true
                ) return@mapNotNull null

                val info = MmkvManager.decodeServerAffiliationInfo(guid)
                    ?: return@mapNotNull null
                if (info.testDelayMillis <= 0L || info.downloadTestedAt <= 0L ||
                    !VerifiedDownloadQualification.isQualified(
                        info.downloadSpeedMbps,
                        info.downloadStability,
                    )
                ) return@mapNotNull null

                Triple(
                    HealthyGuardCandidate(guid, profile.remarks),
                    profile.duplicateIdentity(),
                    VerifiedRankedServer(
                        guid = guid,
                        averageSpeedMbps = info.downloadSpeedMbps,
                        stability = info.downloadStability,
                        ttfbMillis = info.downloadTtfbMillis,
                        delayMillis = info.testDelayMillis,
                        testedAt = info.downloadTestedAt,
                    ),
                )
            }
            .let { entries ->
                val byGuid = entries.associateBy { it.first.guid }
                VerifiedRanking.sort(entries.map { it.third })
                    .mapNotNull { byGuid[it.guid] }
            }
            .distinctBy { it.second }
            .map { it.first }

        val unavailable = candidates.asSequence()
            .filter { isBad(it.guid) }
            .mapTo(HashSet()) { it.guid }
        return HealthyGuardPolicy.selectNext(current, candidates, unavailable)
    }

    // ---------- maintenance (update, test, fill) ----------

    /** Once an hour the Healthy group is retested and sorted again (while the app process lives). */
    private fun startAutoRefresh() {
        synchronized(lock) {
            if (autoRefreshJob?.isActive == true) return
            autoRefreshJob = scope.launch {
                while (true) {
                    delay(RefreshPolicy.nextCheckDelay(_state.value.lastRefreshAt, System.currentTimeMillis()))
                    if (maintenanceActive.value) continue
                    if (!RefreshPolicy.isStale(_state.value.lastRefreshAt, System.currentTimeMillis())) continue
                    if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(
                            withContext(Dispatchers.IO) { hasUnderlyingInternet() },
                        )
                    ) continue
                    val healthy = withContext(Dispatchers.IO) {
                        MmkvManager.decodeServerList(HEALTHY_GROUP_ID).toList()
                    }
                    // Nothing to refresh until the group has been built once.
                    if (healthy.isEmpty()) continue
                    ensureMaintenance(healthy, full = false)
                }
            }
        }
    }

    private fun markRefreshed() {
        val now = System.currentTimeMillis()
        MmkvManager.encodeSettings(KEY_LAST_REFRESH, now)
        _state.update { it.copy(lastRefreshAt = now) }
    }

    /**
     * Starts the maintenance process unless one is already running.
     *
     * @param full true: also update subscriptions and test every server. false: only retest and sort
     *             the Healthy servers (it escalates to the full run if none of them works).
     */
    private fun ensureMaintenance(healthy: List<String>, full: Boolean) {
        synchronized(lock) {
            if (switching || verifiedDownloadActive.get() || maintenanceJob?.isActive == true) return
            maintenanceHealthy = healthy.toHashSet()
            results.value = emptyMap()
            profileCache.clear()
            healthyTestsDone.value = healthy.isEmpty()
            maintenanceActive.value = true
            _state.update {
                it.copy(
                    stage = if (healthy.isEmpty()) HealthyStage.UPDATING_SUBSCRIPTIONS else HealthyStage.TESTING_HEALTHY,
                    testedCount = 0,
                    totalCount = healthy.size,
                    poolCount = healthy.size,
                    error = null,
                )
            }
            maintenanceJob = scope.launch {
                try {
                    runMaintenance(healthy, full || healthy.isEmpty())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "HealthyConnect: maintenance failed", e)
                    _state.update {
                        it.copy(stage = HealthyStage.FAILED, error = e.message ?: e.javaClass.simpleName)
                    }
                } finally {
                    healthyTestsDone.value = true
                    maintenanceActive.value = false
                }
            }
        }
    }

    private suspend fun runMaintenance(healthy: List<String>, full: Boolean) {
        // Bootstrap both pool groups before any network work. Verified must exist even when
        // there is no underlying internet or every candidate fails its deep qualification.
        val groupsCreated = withContext(Dispatchers.IO) {
            val healthyCreated = ensureHealthyGroup()
            val verifiedCreated = ensureVerifiedGroup()
            healthyCreated || verifiedCreated
        }
        if (groupsCreated) {
            _refreshTick.update { it + 1 }
        }
        _automaticDeepTestState.value = AutomaticDeepTestState(running = true)
        val activeDeepTests = ConcurrentHashMap<String, String>()

        // Sort short waves of discovered servers, then deep-test them while discovery continues.
        val discovered = Channel<String>(Channel.UNLIMITED)
        val deepCandidates = Channel<VerifiedCandidate>(Channel.UNLIMITED)
        val attempts = AtomicInteger(0)
        val seen = ConcurrentHashMap.newKeySet<ProfileItem>()
        val poolWasFull = withContext(Dispatchers.IO) { qualifiedVerifiedCount() >= VERIFIED_POOL_SIZE }
        withContext(Dispatchers.IO) {
            healthy.forEach { guid -> MmkvManager.decodeServerConfig(guid)?.let { profileCache[guid] = it } }
        }
        automaticDeepCandidateChannel = discovered
        val coordinator = scope.launch {
            for (firstGuid in discovered) {
                delay(HEALTHY_GRACE_MS)
                val wave = linkedSetOf(firstGuid)
                while (true) {
                    val nextGuid = discovered.tryReceive().getOrNull() ?: break
                    wave.add(nextGuid)
                }
                val ordered = withContext(Dispatchers.IO) {
                    wave.mapNotNull { guid ->
                        val profile = profileCache[guid] ?: MmkvManager.decodeServerConfig(guid)?.also { profileCache[guid] = it }
                            ?: return@mapNotNull null
                        if (!VerifiedDownloadRunPolicy.shouldAttemptCandidate(
                                isCustom = profile.configType == com.v2ray.ang.enums.EConfigType.CUSTOM,
                                isComplex = profile.configType.isComplexType(),
                            ) || !seen.add(profile.duplicateIdentity())
                        ) return@mapNotNull null
                        val delayMillis = results.value[guid]?.takeIf { it > 0L }
                            ?: MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis?.takeIf { it > 0L }
                            ?: return@mapNotNull null
                        VerifiedCandidate(guid, profile, delayMillis)
                    }.sortedWith(compareBy<VerifiedCandidate>({ it.delayMillis }, { it.guid }))
                }
                ordered.forEach { candidate ->
                    deepCandidates.send(candidate)
                    _automaticDeepTestState.update { it.copy(candidateCount = it.candidateCount + 1) }
                }
            }
        }
        val workers = List(VerifiedDownloadRunPolicy.AUTOMATIC_DEEP_TEST_CONCURRENCY) {
            scope.launch {
                for (candidate in deepCandidates) {
                    if (attempts.get() >= VERIFIED_CANDIDATE_LIMIT) break
                    try {
                        runAutomaticDeepCandidate(candidate, attempts, poolWasFull, activeDeepTests)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "HealthyConnect: automatic deep test failed for " + candidate.guid, e)
                    }
                }
            }
        }
        try {
        var fullRun = full
        coroutineScope {
            val update = if (fullRun) async { updateSubscriptions() } else null
            val healthyTest = async {
                try {
                    runBatch(healthy)
                } finally {
                    healthyTestsDone.value = true
                }
            }
            val updateCompleted = update?.await() ?: true
            if (fullRun) {
                if (updateCompleted) {
                    val removedDuplicates = withContext(Dispatchers.IO) { removeDuplicateSourceServers() }
                    if (removedDuplicates > 0) {
                        LogUtil.i(AppConfig.TAG, "HealthyConnect: removed $removedDuplicates duplicate source profiles")
                    }
                }
                _state.update { it.copy(stage = HealthyStage.TESTING_SERVERS) }
            }
            healthyTest.await()
        }

        // A quick run found nothing working in the group: do the full run after all.
        if (!fullRun && healthy.isNotEmpty() && results.value.none { (guid, delay) -> guid in healthy && delay > 0L }) {
            fullRun = true
            _state.update { it.copy(stage = HealthyStage.UPDATING_SUBSCRIPTIONS) }
            val updateCompleted = updateSubscriptions()
            if (updateCompleted) {
                val removedDuplicates = withContext(Dispatchers.IO) { removeDuplicateSourceServers() }
                if (removedDuplicates > 0) {
                    LogUtil.i(AppConfig.TAG, "HealthyConnect: removed $removedDuplicates duplicate source profiles")
                }
            }
        }

        if (fullRun) {
            val candidates = withContext(Dispatchers.IO) { collectCandidates() }
            _state.update { it.copy(stage = HealthyStage.TESTING_SERVERS, totalCount = it.totalCount + candidates.size) }
            runBatch(candidates.map { it.guid })
        }

        } finally {
            automaticDeepCandidateChannel = null
            discovered.close()
            if (!currentCoroutineContext().isActive) coordinator.cancel()
            withContext(NonCancellable) { coordinator.join() }
            deepCandidates.close()
            if (!currentCoroutineContext().isActive) workers.forEach { it.cancel() }
            withContext(NonCancellable) { workers.joinAll() }
            _automaticDeepTestState.update {
                it.copy(running = false, completed = true, currentServers = emptyList())
            }
        }
        val count = syncPool()
        if (withContext(Dispatchers.IO) { hasUnderlyingInternet() == true }) markRefreshed()
        if (count > 0 && results.value.any { it.value > 0L }) {
            _state.update { it.copy(stage = HealthyStage.DONE, poolCount = count, error = null) }
        } else {
            _state.update { it.copy(stage = HealthyStage.FAILED, error = ERROR_NO_HEALTHY) }
        }
    }

    private suspend fun updateSubscriptions(): Boolean {
        val hasSubscriptions = withContext(Dispatchers.IO) {
            MmkvManager.decodeSubscriptions().any { it.subscription.enabled && it.subscription.url.isNotEmpty() }
        }
        if (!hasSubscriptions) return true

        return coroutineScope {
            // Keep the subscription update as a child of maintenance. Cancelling maintenance must
            // also cancel this network operation instead of leaving it running in the app scope.
            val job = async(Dispatchers.IO) {
                try {
                    AngConfigManager.updateConfigViaSubAll()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "HealthyConnect: subscription update failed", e)
                    null
                }
            }
            // A timed-out update must not continue in the background while duplicate cleanup starts.
            val result = withTimeoutOrNull(UPDATE_TIMEOUT_MS) { job.await() }
            if (result == null) {
                job.cancel()
                job.join()
                return@coroutineScope false
            }
            if (result.configCount > 0) {
                SettingsChangeManager.makeSetupGroupTab()
                _refreshTick.update { it + 1 }
            }
            true
        }
    }

    /**
     * Removes duplicate source profiles after subscription updates and before the full candidate
     * test. Managed Healthy/Verified copies are excluded. The currently selected source profile is
     * preferred, and profiles referenced by multiple groups are preserved rather than risking a
     * dangling reference.
     */
    private fun removeDuplicateSourceServers(): Int {
        val allGroupIds = (
            listOf(AppConfig.DEFAULT_SUBSCRIPTION_ID) +
                MmkvManager.decodeSubscriptions().map { it.guid }
            ).distinct()
        val allGroups = allGroupIds.associateWith { MmkvManager.decodeServerList(it).toList() }
        val referenceCounts = allGroups.values.flatten().groupingBy { it }.eachCount()
        val sourceGroups = allGroups.filterKeys {
            it != HEALTHY_GROUP_ID && it != VERIFIED_GROUP_ID
        }

        val selected = MmkvManager.getSelectServer()
        val selectedIsSource = selected != null && sourceGroups.values.any { selected in it }
        val seen = HashSet<ProfileItem>()
        if (selectedIsSource) {
            MmkvManager.decodeServerConfig(selected!!)?.let { profile ->
                if (!profile.configType.isComplexType()) seen.add(profile.duplicateIdentity())
            }
        }

        val duplicatesByGroup = LinkedHashMap<String, MutableList<String>>()
        sourceGroups.forEach { (groupId, guids) ->
            guids.forEach guidLoop@{ guid ->
                if (guid == selected) return@guidLoop
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@guidLoop
                if (profile.configType.isComplexType()) return@guidLoop
                if (!seen.add(profile.duplicateIdentity())) {
                    if (referenceCounts[guid] == 1) {
                        duplicatesByGroup.getOrPut(groupId) { ArrayList() }.add(guid)
                    } else {
                        LogUtil.w(
                            AppConfig.TAG,
                            "HealthyConnect: preserving duplicate $guid because it is referenced by multiple groups",
                        )
                    }
                }
            }
        }

        val removed = duplicatesByGroup.values.sumOf { it.size }
        duplicatesByGroup.forEach { (groupId, guids) ->
            MmkvManager.removeServers(guids, groupId)
        }
        if (removed > 0) {
            SettingsChangeManager.makeSetupGroupTab()
            _refreshTick.update { it + 1 }
        }
        return removed
    }

    private class Candidate(val guid: String, val profile: ProfileItem)

    /** Every non-Healthy, non-complex server, one entry per distinct endpoint. */
    private fun collectCandidates(): List<Candidate> {
        val healthyIds = MmkvManager.decodeServerList(HEALTHY_GROUP_ID).toHashSet()
        val seen = HashSet<ProfileItem>()
        val out = ArrayList<Candidate>()
        for (guid in MmkvManager.decodeAllServerList()) {
            if (guid in healthyIds) continue
            val profile = MmkvManager.decodeServerConfig(guid) ?: continue
            if (profile.configType.isComplexType()) continue
            if (!seen.add(profile.duplicateIdentity())) continue
            profileCache[guid] = profile
            out += Candidate(guid, profile)
        }
        return out
    }

    /**
     * Tests [guids] in the core test service. Previous speeds stay stored until a server is retested.
     * If the service is cancelled by another part of the app, or stops reporting, the servers
     * without a fresh result are sent again (bounded retries).
     */
    private suspend fun runBatch(guids: List<String>) {
        if (guids.isEmpty()) return

        var pending = guids
        var resends = 0
        while (pending.isNotEmpty()) {
            val outcome = runOneRequest(pending)
            if (outcome == BatchOutcome.FINISHED) return

            val fresh = results.value
            pending = guids.filterNot { fresh.containsKey(it) }
            if (pending.isEmpty() || resends >= MAX_BATCH_RESENDS) return
            resends++
            LogUtil.w(AppConfig.TAG, "HealthyConnect: batch $outcome, resending ${pending.size} servers ($resends)")
            delay(RESEND_DELAY_MS)
        }
    }

    private suspend fun runOneRequest(guids: List<String>): BatchOutcome {
        val requestId = UUID.randomUUID().toString()
        val done = CompletableDeferred<Boolean>()
        myRequests.add(requestId)
        pendingBatches[requestId] = done
        try {
            MessageHelper.sendMsg2TestService(
                app,
                TestServiceMessage(
                    key = AppConfig.MSG_MEASURE_CONFIG_START,
                    serverGuids = guids,
                    onlyTcp = false
                ),
                requestId
            )
            val deadline = System.currentTimeMillis() + BATCH_TIMEOUT_MS
            var lastProgress = results.value.size
            while (true) {
                val cancelled = withTimeoutOrNull(IDLE_TIMEOUT_MS) { done.await() }
                if (cancelled != null) {
                    return if (cancelled) BatchOutcome.CANCELLED else BatchOutcome.FINISHED
                }
                // No event for a while: keep waiting only while results are still arriving.
                val progress = results.value.size
                if (progress == lastProgress || System.currentTimeMillis() > deadline) {
                    return BatchOutcome.STALLED
                }
                lastProgress = progress
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "HealthyConnect: test request failed", e)
            return BatchOutcome.STALLED
        } finally {
            myRequests.remove(requestId)
            pendingBatches.remove(requestId)
        }
    }

    private fun record(guid: String, delayMillis: Long) {
        results.update { it + (guid to delayMillis) }
        val positiveCount = results.value.values.count { it > 0L }.coerceAtMost(POOL_SIZE)
        _state.update {
            it.copy(
                testedCount = (it.testedCount + 1).coerceAtMost(it.totalCount.coerceAtLeast(1)),
                poolCount = maxOf(it.poolCount, positiveCount),
            )
        }
        if (delayMillis > 0L) {
            automaticDeepCandidateChannel?.trySend(guid)
            schedulePoolSync()
        }
    }

    private fun qualifiedVerifiedCount(): Int =
        MmkvManager.decodeServerList(VERIFIED_GROUP_ID).count { guid ->
            val info = MmkvManager.decodeServerAffiliationInfo(guid) ?: return@count false
            info.testDelayMillis > 0L && info.downloadTestedAt > 0L &&
                VerifiedDownloadQualification.isQualified(info.downloadSpeedMbps, info.downloadStability)
        }

    private suspend fun runAutomaticDeepCandidate(
        candidate: VerifiedCandidate,
        attempts: AtomicInteger,
        poolWasFull: Boolean,
        activeDeepTests: ConcurrentHashMap<String, String>,
    ) {
        if (!poolWasFull && withContext(Dispatchers.IO) { qualifiedVerifiedCount() >= VERIFIED_POOL_SIZE }) return
        if (attempts.incrementAndGet() > VERIFIED_CANDIDATE_LIMIT) return
        _state.update { it.copy(stage = HealthyStage.TESTING_SERVERS) }
        _automaticDeepTestState.update { it.copy(testedCount = it.testedCount + 1) }
        activeDeepTests[candidate.guid] = candidate.profile.remarks.ifBlank { candidate.guid }
        _automaticDeepTestState.update { it.copy(currentServers = activeDeepTests.values.toList()) }

        try {
            val result = VerifiedDownloadWorker(app).test(candidate.guid)
            if (result == null) {
                _automaticDeepTestState.update {
                    it.copy(failedCount = it.failedCount + 1, latestFailure = "qualification")
                }
                LogUtil.i(AppConfig.TAG, "HealthyConnect: automatic deep candidate rejected by qualification " + candidate.guid)
                return
            }

            _automaticDeepTestState.update { it.copy(qualifiedCount = it.qualifiedCount + 1) }
            if (publishAutomaticVerifiedCandidate(candidate, result, poolWasFull)) {
                _automaticDeepTestState.update { it.copy(admittedCount = it.admittedCount + 1) }
                LogUtil.i(AppConfig.TAG, "HealthyConnect: immediately admitted deep-qualified candidate " + candidate.guid)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            _automaticDeepTestState.update {
                it.copy(failedCount = it.failedCount + 1, latestFailure = automaticDeepFailureLabel(e))
            }
            if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(withContext(Dispatchers.IO) { hasUnderlyingInternet() })) {
                throw IllegalStateException("Underlying internet was lost during automatic deep testing", e)
            }
            LogUtil.w(AppConfig.TAG, "HealthyConnect: automatic deep candidate failed for " + candidate.guid + ": " + e.message)
        } catch (e: Exception) {
            _automaticDeepTestState.update {
                it.copy(failedCount = it.failedCount + 1, latestFailure = automaticDeepFailureLabel(e))
            }
            throw e
        } finally {
            activeDeepTests.remove(candidate.guid)
            _automaticDeepTestState.update { it.copy(currentServers = activeDeepTests.values.toList()) }
        }
    }

    private fun automaticDeepFailureLabel(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        val phase = chain.firstNotNullOfOrNull { cause ->
            val message = cause.message.orEmpty()
            val parsed = message.substringAfter("failed during ", "")
            parsed.takeIf { it.isNotBlank() && it != message }?.substringBefore(' ')
        }
        val deepestName = chain.lastOrNull()?.javaClass?.simpleName?.takeIf { it.isNotBlank() }
        return listOfNotNull(phase, deepestName).joinToString(" · ").ifBlank { error.javaClass.simpleName }
    }

    private suspend fun publishAutomaticVerifiedCandidate(
        candidate: VerifiedCandidate,
        result: VerifiedDownloadResult,
        allowReplacement: Boolean,
    ): Boolean = poolMutex.withLock {
        withContext(Dispatchers.IO) {
            val selected = MmkvManager.getSelectServer()
            val current = MmkvManager.decodeServerList(VERIFIED_GROUP_ID).mapNotNull { guid ->
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
                val info = MmkvManager.decodeServerAffiliationInfo(guid) ?: return@mapNotNull null
                if (info.testDelayMillis <= 0L || info.downloadTestedAt <= 0L ||
                    !VerifiedDownloadQualification.isQualified(info.downloadSpeedMbps, info.downloadStability) ||
                    profile.description?.startsWith(VERIFIED_PENDING_PREFIX) == true
                ) return@mapNotNull null
                VerifiedCandidate(guid, profile, info.testDelayMillis, info.downloadSpeedMbps,
                    info.downloadStability, info.downloadTtfbMillis, info.downloadTestedAt)
            }.distinctBy { it.profile.duplicateIdentity() }
            if (current.any { it.profile.duplicateIdentity() == candidate.profile.duplicateIdentity() }) return@withContext false
            val selectedCandidate = current.firstOrNull { it.guid == selected }
            val byGuid = current.associateBy { it.guid }
            val retained = buildList {
                selectedCandidate?.let(::add)
                VerifiedRanking.sort(current.filterNot { it.guid == selected }.map { it.ranked() })
                    .take(VerifiedDownloadRunPolicy.remainingPoolSlots(size))
                    .forEach { ranked -> byGuid[ranked.guid]?.let(::add) }
            }.toMutableList()
            val staged = QualifiedVerifiedCandidate(candidate, result, Utils.getUuid())
            if (retained.size >= VERIFIED_POOL_SIZE) {
                if (!allowReplacement) return@withContext false
                val replacement = VerifiedRanking.replacementTarget(retained.map { it.ranked() }, staged.ranked(), selected)
                    ?: return@withContext false
                retained.removeAll { it.guid == replacement }
            }
            publishVerifiedPool(retained, listOf(staged))
            true
        }
    }

    // ---------- the Verified group ----------

    private data class VerifiedCandidate(
        val guid: String,
        val profile: ProfileItem,
        val delayMillis: Long,
        val averageSpeedMbps: Double = Double.NaN,
        val stability: Double = Double.NaN,
        val ttfbMillis: Long = Long.MAX_VALUE,
        val testedAt: Long = 0L,
    ) {
        fun ranked(guidOverride: String = guid) = VerifiedRankedServer(
            guid = guidOverride,
            averageSpeedMbps = averageSpeedMbps,
            stability = stability,
            ttfbMillis = ttfbMillis,
            delayMillis = delayMillis,
            testedAt = testedAt,
        )
    }

    private data class QualifiedVerifiedCandidate(
        val candidate: VerifiedCandidate,
        val result: VerifiedDownloadResult,
        val verifiedGuid: String = candidate.guid,
    ) {
        fun ranked() = VerifiedRankedServer(
            guid = verifiedGuid,
            averageSpeedMbps = result.speedMbps,
            stability = result.stability,
            ttfbMillis = result.averageTtfbMillis,
            delayMillis = candidate.delayMillis,
            testedAt = result.testedAt,
        )
    }

    /**
     * Deep-tests Healthy candidates. Vacancies are filled first; when the pool starts full,
     * a candidate may replace only the weakest non-selected entry it strictly outranks.
     */
    private suspend fun refreshVerifiedPool(): Boolean {
        if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(
                withContext(Dispatchers.IO) { hasUnderlyingInternet() },
            )
        ) {
            LogUtil.w(AppConfig.TAG, "HealthyConnect: skipping Verified refill without validated underlying internet")
            return false
        }
        val currentGuids = withContext(Dispatchers.IO) {
            MmkvManager.decodeServerList(VERIFIED_GROUP_ID).toList()
        }
        val selected = withContext(Dispatchers.IO) { MmkvManager.getSelectServer() }
        val currentQualified = withContext(Dispatchers.IO) {
            currentGuids.mapNotNull { guid ->
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
                val info = MmkvManager.decodeServerAffiliationInfo(guid) ?: return@mapNotNull null
                if (info.testDelayMillis <= 0L || info.downloadTestedAt <= 0L ||
                    !VerifiedDownloadQualification.isQualified(
                        info.downloadSpeedMbps,
                        info.downloadStability,
                    ) || profile.description?.startsWith(VERIFIED_PENDING_PREFIX) == true
                ) return@mapNotNull null
                VerifiedCandidate(
                    guid = guid,
                    profile = profile,
                    delayMillis = info.testDelayMillis,
                    averageSpeedMbps = info.downloadSpeedMbps,
                    stability = info.downloadStability,
                    ttfbMillis = info.downloadTtfbMillis,
                    testedAt = info.downloadTestedAt,
                )
            }.sortedBy { it.guid != selected }
                .distinctBy { it.profile.duplicateIdentity() }
        }

        val selectedQualified = currentQualified.firstOrNull { it.guid == selected }
        val selectedIsStale = selected != null && selected in currentGuids && selectedQualified == null
        // Keep the active profile in the pool if it is qualified. Rank the remaining entries
        // consistently and cap the staged starting pool at the accepted maximum.
        val rankedByGuid = currentQualified.associateBy { it.guid }
        val retained = buildList {
            selectedQualified?.let(::add)
            VerifiedRanking.sort(
                currentQualified.filterNot { it.guid == selected }.map { it.ranked() },
            ).take(VerifiedDownloadRunPolicy.remainingPoolSlots(size)).forEach { ranked ->
                rankedByGuid[ranked.guid]?.let(::add)
            }
        }.toMutableList()
        val selectedStaleProfile = if (selectedIsStale && selected != null) {
            withContext(Dispatchers.IO) { MmkvManager.decodeServerConfig(selected) }
                ?: throw IllegalStateException("Selected Verified profile is missing; preserving the existing pool")
        } else {
            null
        }

        // Exclude every existing qualified identity, not only the ten retained entries, so a
        // duplicate from Healthy cannot re-enter under a new GUID during pool trimming.
        val excludedIdentities = currentQualified.mapTo(HashSet()) { it.profile.duplicateIdentity() }
        selectedStaleProfile?.let { excludedIdentities.add(it.duplicateIdentity()) }
        val candidates = withContext(Dispatchers.IO) {
            collectVerifiedCandidates(excludedIdentities).take(VERIFIED_CANDIDATE_LIMIT)
        }
        if (verifiedDownloadActive.get()) {
            _verifiedDownloadState.update {
                it.copy(totalCount = candidates.size, testedCount = 0, currentServer = "")
            }
        }
        if (candidates.isEmpty()) {
            val desired = retained.mapTo(HashSet()) { it.guid }
            if (currentGuids.toSet() != desired || currentGuids.size != desired.size) {
                val published = withContext(Dispatchers.IO) {
                    if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(hasUnderlyingInternet())) {
                        false
                    } else {
                        publishVerifiedPool(retained, emptyList())
                        true
                    }
                }
                if (!published) return false
            }
            return true
        }

        _state.update { it.copy(totalCount = it.totalCount + candidates.size) }
        val worker = VerifiedDownloadWorker(app)
        val qualified = ArrayList<QualifiedVerifiedCandidate>(VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE)
        val poolWasFullAtStart = retained.size >= VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE
        for (candidate in candidates) {
            if (!kotlin.coroutines.coroutineContext.isActive) throw CancellationException()
            if (verifiedDownloadActive.get()) {
                _verifiedDownloadState.update { it.copy(currentServer = candidate.profile.remarks) }
            }
            try {
                val result = worker.test(candidate.guid)
                if (result != null) {
                    val staged = QualifiedVerifiedCandidate(
                        candidate = candidate,
                        result = result,
                        verifiedGuid = Utils.getUuid(),
                    )
                    val stagedPool = buildList {
                        retained.forEach { add(it.ranked()) }
                        qualified.forEach { add(it.ranked()) }
                    }
                    if (stagedPool.size < VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE) {
                        qualified += staged
                    } else {
                        val replacementGuid = VerifiedRanking.replacementTarget(
                            entries = stagedPool,
                            candidate = staged.ranked(),
                            protectedGuid = selected,
                        )
                        if (replacementGuid != null) {
                            retained.removeAll { it.guid == replacementGuid }
                            qualified.removeAll { it.verifiedGuid == replacementGuid }
                            qualified += staged
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(
                        withContext(Dispatchers.IO) { hasUnderlyingInternet() },
                    )
                ) {
                    throw IllegalStateException(
                        "Underlying internet was lost during automatic Verified refill",
                        e,
                    )
                }
                LogUtil.w(
                    AppConfig.TAG,
                    "HealthyConnect: automatic Verified candidate failed for ${candidate.guid}: ${e.message}",
                )
            }
            _state.update {
                it.copy(testedCount = (it.testedCount + 1).coerceAtMost(it.totalCount.coerceAtLeast(1)))
            }
            if (verifiedDownloadActive.get()) {
                _verifiedDownloadState.update {
                    it.copy(testedCount = it.testedCount + 1, currentServer = "")
                }
            }
            // A run that began with vacancies stops as soon as the ten slots are filled.
            // A run that began full scans its bounded candidate set for objectively better replacements.
            if (!poolWasFullAtStart &&
                retained.size + qualified.size >= VerifiedDownloadRunPolicy.VERIFIED_POOL_SIZE
            ) break
        }

        if (qualified.isEmpty()) {
            val desired = retained.mapTo(HashSet()) { it.guid }
            if (currentGuids.toSet() != desired || currentGuids.size != desired.size) {
                val published = withContext(Dispatchers.IO) {
                    if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(hasUnderlyingInternet())) {
                        false
                    } else {
                        publishVerifiedPool(retained, emptyList())
                        true
                    }
                }
                if (!published) return false
            }
            return true
        }
        val published = withContext(Dispatchers.IO) {
            if (VerifiedDownloadRunPolicy.shouldAbortNetworkDependentRun(hasUnderlyingInternet())) {
                false
            } else {
                publishVerifiedPool(retained, qualified)
                true
            }
        }
        if (!published) {
            throw IllegalStateException(
                "Underlying internet was lost before automatic Verified results could be published",
            )
        }
        return true
    }

    /** Healthy candidates are distinct, latency-positive and always considered fastest first. */
    private fun collectVerifiedCandidates(
        excludedIdentities: Set<ProfileItem>,
    ): List<VerifiedCandidate> {
        val seen = HashSet<ProfileItem>()
        return MmkvManager.decodeServerList(HEALTHY_GROUP_ID)
            .mapNotNull { guid ->
                val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
                if (!VerifiedDownloadRunPolicy.shouldAttemptCandidate(
                        isCustom = profile.configType == com.v2ray.ang.enums.EConfigType.CUSTOM,
                        isComplex = profile.configType.isComplexType(),
                    )
                ) return@mapNotNull null
                val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
                if (delay <= 0L) return@mapNotNull null
                val identity = profile.duplicateIdentity()
                if (identity in excludedIdentities || !seen.add(identity)) return@mapNotNull null
                VerifiedCandidate(guid, profile, delay)
            }
            .sortedWith(compareBy<VerifiedCandidate>({ it.delayMillis }, { it.guid }))
    }

    /**
     * Replaces the group index only after every candidate result has been staged in memory. The
     * selected old profile is retained but has its latency eligibility cleared if it did not pass.
     */
    private fun publishVerifiedPool(
        retained: List<VerifiedCandidate>,
        qualified: List<QualifiedVerifiedCandidate>,
    ) {
        val profiles = LinkedHashMap<String, ProfileItem>()
        retained.forEach { entry ->
            profiles[entry.guid] = entry.profile.copy(subscriptionId = VERIFIED_GROUP_ID)
        }

        val newGuids = ArrayList<String>(qualified.size)
        qualified.forEach { item ->
            val guid = item.verifiedGuid
            newGuids += guid
            profiles[guid] = item.candidate.profile.copy(
                subscriptionId = VERIFIED_GROUP_ID,
                addedTime = System.currentTimeMillis(),
            )
            MmkvManager.encodeServerDownloadResult(
                guid = guid,
                speedMbps = item.result.speedMbps,
                stability = item.result.stability,
                ttfbMillis = item.result.averageTtfbMillis,
                testedAt = item.result.testedAt,
            )
            MmkvManager.encodeServerTestDelayMillis(guid, item.candidate.delayMillis)
        }

        val current = MmkvManager.decodeServerList(VERIFIED_GROUP_ID)
        val selected = MmkvManager.getSelectServer()
        ensureVerifiedGroup()
        try {
            if (profiles.isEmpty()) {
                if (selected != null && selected in current) {
                    // Keep the selected profile payload while removing it from the eligible pool.
                    MmkvManager.removeServers(current.filterNot { it == selected }, VERIFIED_GROUP_ID)
                    MmkvManager.encodeServerList(mutableListOf(), VERIFIED_GROUP_ID)
                } else {
                    MmkvManager.removeServers(current, VERIFIED_GROUP_ID)
                }
            } else {
                MmkvManager.saveServerProfiles(
                    profiles = profiles,
                    rawConfigs = emptyMap(),
                    subscriptionId = VERIFIED_GROUP_ID,
                    append = false,
                    preserveCurrentSelection = selected != null && selected in current && selected !in profiles.keys,
                )
            }
        } catch (e: Exception) {
            MmkvManager.removeServers(newGuids, VERIFIED_GROUP_ID)
            throw e
        }
        _refreshTick.update { it + 1 }
    }

    /** Creates the empty Verified group before qualification starts; safe to call repeatedly. */
    private fun ensureVerifiedGroup(): Boolean {
        if (!VerifiedGroupBootstrapPolicy.shouldCreateGroup(
                MmkvManager.decodeSubscription(VERIFIED_GROUP_ID) != null,
            )
        ) return false
        MmkvManager.encodeSubscription(
            VERIFIED_GROUP_ID,
            SubscriptionItem(remarks = VERIFIED_GROUP_NAME, enabled = true),
        )
        SettingsChangeManager.makeSetupGroupTab()
        return true
    }

    // ---------- the Healthy group ----------

    /** Creates the empty Healthy group if it does not exist. Returns true when it was created. */
    private fun ensureHealthyGroup(): Boolean {
        if (MmkvManager.decodeSubscription(HEALTHY_GROUP_ID) != null) return false
        MmkvManager.encodeSubscription(
            HEALTHY_GROUP_ID,
            SubscriptionItem(remarks = HEALTHY_GROUP_NAME, enabled = true)
        )
        SettingsChangeManager.makeSetupGroupTab()
        return true
    }

    /** Updates the group shortly after new working servers show up, at most once per interval. */
    private fun schedulePoolSync() {
        if (!poolSyncPending.compareAndSet(false, true)) return
        scope.launch {
            try {
                delay(POOL_SYNC_INTERVAL_MS)
                syncPool()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: pool sync failed", e)
            } finally {
                poolSyncPending.set(false)
            }
        }
    }

    private suspend fun syncPool(): Int =
        poolMutex.withLock { withContext(Dispatchers.IO) { syncPoolBlocking() } }

    /**
     * Brings the Healthy group in line with the best [POOL_SIZE] known servers: working servers are
     * added as copies, slower ones beyond the limit are removed, and the group is sorted fastest
     * first. Kept servers keep their identity, so the connected server is never swapped under the
     * running VPN. Servers not retested yet keep their previous speed.
     *
     * @return the number of servers in the group afterwards (an unchanged group if nothing works).
     */
    private fun syncPoolBlocking(): Int {
        val poolList = MmkvManager.decodeServerList(HEALTHY_GROUP_ID)
        val poolSet = poolList.toHashSet()

        val entries = ArrayList<RankedServer>()
        val poolProfiles = HashMap<String, ProfileItem>()
        for (guid in poolList) {
            val profile = MmkvManager.decodeServerConfig(guid) ?: continue
            poolProfiles[guid] = profile
            val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
            entries += RankedServer(guid, profile, delay)
        }
        for ((guid, delay) in results.value) {
            if (delay <= 0L || guid in poolSet) continue
            val profile = profileCache[guid] ?: MmkvManager.decodeServerConfig(guid) ?: continue
            entries += RankedServer(guid, profile, delay)
        }

        val top = HealthyRanking.top(entries, POOL_SIZE)
        if (top.isEmpty()) return poolList.size

        ensureHealthyGroup()

        val topIdentities = top.mapTo(HashSet()) { it.profile.duplicateIdentity() }
        val poolByIdentity = HashMap<ProfileItem, String>()
        val surplus = ArrayList<String>()
        for (guid in poolList) {
            val profile = poolProfiles[guid]
            if (profile == null) {
                surplus += guid
                continue
            }
            if (poolByIdentity.putIfAbsent(profile.duplicateIdentity(), guid) != null) surplus += guid
        }

        val selected = MmkvManager.getSelectServer()
        val toRemove = ArrayList<String>(surplus)
        poolByIdentity.forEach { (identity, guid) ->
            if (identity !in topIdentities) toRemove += guid
        }
        toRemove.removeAll { it == selected }

        val newProfiles = LinkedHashMap<String, ProfileItem>()
        val newDelays = HashMap<String, Long>()
        var changed = toRemove.isNotEmpty()

        // New profiles go to the head of the group, so insert slowest first.
        top.asReversed().forEach { ranked ->
            val identity = ranked.profile.duplicateIdentity()
            val existing = poolByIdentity[identity]
            if (existing != null) {
                val stored = MmkvManager.decodeServerAffiliationInfo(existing)?.testDelayMillis ?: 0L
                if (stored != ranked.delayMillis) {
                    MmkvManager.encodeServerTestDelayMillis(existing, ranked.delayMillis)
                    changed = true
                }
            } else {
                val guid = Utils.getUuid()
                newProfiles[guid] = ranked.profile.copy(
                    subscriptionId = HEALTHY_GROUP_ID,
                    addedTime = System.currentTimeMillis()
                )
                newDelays[guid] = ranked.delayMillis
            }
        }

        if (toRemove.isNotEmpty()) {
            MmkvManager.removeServers(toRemove, HEALTHY_GROUP_ID)
        }
        if (newProfiles.isNotEmpty()) {
            MmkvManager.saveServerProfiles(newProfiles, emptyMap(), HEALTHY_GROUP_ID, append = true)
            newDelays.forEach { (guid, delay) -> MmkvManager.encodeServerTestDelayMillis(guid, delay) }
            changed = true
        }
        if (changed) {
            try {
                AngConfigManager.sortByTestResultsForSub(HEALTHY_GROUP_ID)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: sorting the Healthy group failed", e)
            }
            _refreshTick.update { it + 1 }
        }
        return MmkvManager.decodeServerList(HEALTHY_GROUP_ID).size
    }
}
