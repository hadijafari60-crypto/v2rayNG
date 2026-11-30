package com.v2ray.ang.healthy

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.LauncherManager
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class HealthyStage {
    IDLE,
    UPDATING_SUBSCRIPTIONS,
    TESTING_HEALTHY,
    TESTING_SERVERS,
    DONE,
    FAILED,
}

/**
 * [selecting] is true from the Connect press until the VPN is up (or the attempt is cancelled).
 * [stage] describes the background pool maintenance, which is independent of [selecting].
 */
data class HealthyState(
    val stage: HealthyStage = HealthyStage.IDLE,
    val selecting: Boolean = false,
    val testedCount: Int = 0,
    val totalCount: Int = 0,
    val poolCount: Int = 0,
    val error: String? = null,
)

/**
 * Connect flow of the home screen.
 *
 * - Connect with no Healthy group: update subscriptions, speed-test, connect to the fastest server
 *   as soon as a few results exist, keep testing, and finally store the best [POOL_SIZE] servers
 *   in the Healthy group.
 * - Connect with a Healthy group: speed-test the Healthy servers first, connect to the fastest,
 *   and refresh the pool in the background.
 * - Pressing the button while connected disconnects; background maintenance keeps running.
 *
 * Everything here lives in the UI process and uses only existing app services: the subscription
 * updater, the core test service and the profile storage. The object owns its own scope, so
 * maintenance is not cancelled by VPN stop or by pressing the button again.
 *
 * The core test service is shared with the rest of the app, and other screens may cancel it
 * (a manual test, or the main screen being closed). A cancelled or stalled batch is therefore
 * resumed with only the servers that have no result yet.
 */
object HealthyConnect {
    const val HEALTHY_GROUP_ID = "healthy_pool_group"
    const val HEALTHY_GROUP_NAME = "Healthy"
    const val POOL_SIZE = 50

    /** Daemon -> UI traffic snapshot. Chosen to stay clear of the upstream MSG_* values. */
    const val MSG_TRAFFIC_STATS_UPDATE = 9

    const val ERROR_NO_SERVER = "NO_SERVER"
    const val ERROR_NO_HEALTHY = "NO_HEALTHY_SERVERS"
    const val ERROR_NEEDS_UI = "NEEDS_VPN_PERMISSION"

    private const val EARLY_RESULTS = 3
    private const val EARLY_GRACE_MS = 6_000L
    private const val UPDATE_TIMEOUT_MS = 90_000L
    private const val BATCH_TIMEOUT_MS = 20 * 60_000L
    private const val IDLE_TIMEOUT_MS = 120_000L
    private const val MAX_BATCH_RESENDS = 6
    private const val RESEND_DELAY_MS = 2_000L
    private const val START_WAIT_MS = 25_000L

    private enum class BatchOutcome { FINISHED, CANCELLED, STALLED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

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
    private val results = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val maintenanceActive = MutableStateFlow(false)
    private val healthyTestsDone = MutableStateFlow(true)

    @Volatile
    private var maintenanceHealthy: Set<String> = emptySet()
    private var selectionJob: Job? = null
    private var maintenanceJob: Job? = null
    private var selectionGen = 0L

    private val myRequests: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Completes with true when the request was cancelled, false when it finished normally. */
    private val pendingBatches = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    /** True while a background update/test/fill run is active. */
    fun isBusy(): Boolean = maintenanceActive.value

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val message = intent ?: return
            val requestId = message.getStringExtra(MessageHelper.EXTRA_REQUEST_ID).orEmpty()
            when (message.getIntExtra("key", 0)) {
                AppConfig.MSG_STATE_RUNNING,
                AppConfig.MSG_STATE_START_SUCCESS -> _running.value = true

                AppConfig.MSG_STATE_NOT_RUNNING,
                AppConfig.MSG_STATE_STOP_SUCCESS,
                AppConfig.MSG_STATE_START_FAILURE -> _running.value = false

                MSG_TRAFFIC_STATS_UPDATE -> message
                    .serializable<TrafficStatsUiState>("content")
                    ?.let(TrafficStatsUiStateStore::update)

                AppConfig.MSG_MEASURE_CONFIG_SUCCESS -> {
                    if (requestId in myRequests) {
                        message.serializable<RealPingResult>("content")?.let { record(it.guid, it.delayMillis) }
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
        // Asks the daemon to report its current running state.
        MessageHelper.sendMsg2Service(app, AppConfig.MSG_REGISTER_CLIENT, "")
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

    // ---------- selection (connect) ----------

    private fun currentGen(): Long = synchronized(lock) { selectionGen }

    private fun cancelSelection() {
        synchronized(lock) { selectionGen++ }
        selectionJob?.cancel()
        selectionJob = null
        _state.update { it.copy(selecting = false) }
    }

    private fun startSelection() {
        val gen = synchronized(lock) { ++selectionGen }
        selectionJob?.cancel()
        selectionJob = scope.launch {
            _state.update { it.copy(selecting = true, error = null) }
            try {
                val healthy = withContext(Dispatchers.IO) {
                    MmkvManager.decodeServerList(HEALTHY_GROUP_ID).toList()
                }
                ensureMaintenance(healthy)
                val healthySet = maintenanceHealthy

                var target: String? = null
                if (healthySet.isNotEmpty()) {
                    healthyTestsDone.first { it }
                    target = bestGuid(healthySet)
                }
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

    private fun positives(map: Map<String, Long>, only: Set<String>?): Map<String, Long> =
        map.filter { (guid, delay) -> delay > 0L && (only == null || guid in only) }

    private fun bestGuid(only: Set<String>? = null): String? =
        positives(results.value, only).entries
            .sortedWith(compareBy<Map.Entry<String, Long>>({ it.value }, { it.key }))
            .firstOrNull()?.key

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

    // ---------- maintenance (update, test, fill) ----------

    private fun ensureMaintenance(healthy: List<String>) {
        synchronized(lock) {
            if (maintenanceJob?.isActive == true) return
            maintenanceHealthy = healthy.toHashSet()
            results.value = emptyMap()
            healthyTestsDone.value = healthy.isEmpty()
            maintenanceActive.value = true
            _state.update {
                HealthyState(
                    stage = if (healthy.isEmpty()) HealthyStage.UPDATING_SUBSCRIPTIONS else HealthyStage.TESTING_HEALTHY,
                    selecting = it.selecting,
                    totalCount = healthy.size,
                    poolCount = healthy.size,
                )
            }
            maintenanceJob = scope.launch {
                try {
                    runMaintenance(healthy)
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

    private suspend fun runMaintenance(healthy: List<String>) {
        coroutineScope {
            val update = async { updateSubscriptions() }
            val healthyTest = async {
                try {
                    runBatch(healthy)
                } finally {
                    healthyTestsDone.value = true
                }
            }
            update.await()
            _state.update { it.copy(stage = HealthyStage.TESTING_SERVERS) }
            healthyTest.await()
        }

        val candidates = withContext(Dispatchers.IO) { collectCandidates() }
        _state.update { it.copy(stage = HealthyStage.TESTING_SERVERS, totalCount = it.totalCount + candidates.size) }
        runBatch(candidates.map { it.guid })

        val count = withContext(Dispatchers.IO) { savePool(healthy, candidates) }
        _state.update {
            if (count > 0) {
                it.copy(stage = HealthyStage.DONE, poolCount = count, error = null)
            } else {
                it.copy(stage = HealthyStage.FAILED, error = ERROR_NO_HEALTHY)
            }
        }
    }

    private suspend fun updateSubscriptions() {
        val hasSubscriptions = withContext(Dispatchers.IO) {
            MmkvManager.decodeSubscriptions().any { it.subscription.enabled && it.subscription.url.isNotEmpty() }
        }
        if (!hasSubscriptions) return

        val job = scope.async(Dispatchers.IO) {
            try {
                AngConfigManager.updateConfigViaSubAll()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "HealthyConnect: subscription update failed", e)
                null
            }
        }
        // A slow or blocked subscription must not hold back testing of the servers we already have.
        val result = withTimeoutOrNull(UPDATE_TIMEOUT_MS) { job.await() }
        if (result != null && result.configCount > 0) {
            SettingsChangeManager.makeSetupGroupTab()
            _refreshTick.update { it + 1 }
        }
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
            out += Candidate(guid, profile)
        }
        return out
    }

    /** A server has a result once its delay is non-zero (positive = ok, negative = failed). */
    private fun hasResult(guid: String): Boolean {
        val delay = results.value[guid]
            ?: MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis
            ?: 0L
        return delay != 0L
    }

    /**
     * Tests [guids] in the core test service. If the service is cancelled by another part of the
     * app, or stops reporting, the servers without a result are sent again (bounded retries).
     */
    private suspend fun runBatch(guids: List<String>) {
        if (guids.isEmpty()) return
        withContext(Dispatchers.IO) { MmkvManager.clearAllTestDelayResults(guids) }

        var pending = guids
        var resends = 0
        while (pending.isNotEmpty()) {
            val outcome = runOneRequest(pending)
            if (outcome == BatchOutcome.FINISHED) return

            pending = withContext(Dispatchers.IO) { guids.filterNot { hasResult(it) } }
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
    }

    /**
     * Replaces the Healthy group with copies of the best [POOL_SIZE] servers.
     * Copies (not moves) keep the pool intact when a subscription is refreshed.
     *
     * @return the number of servers stored, or 0 when nothing worked (the old pool is kept).
     */
    private fun savePool(healthy: List<String>, candidates: List<Candidate>): Int {
        val entries = ArrayList<RankedServer>(healthy.size + candidates.size)

        fun add(guid: String, known: ProfileItem?) {
            val profile = known ?: MmkvManager.decodeServerConfig(guid) ?: return
            val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis
                ?: results.value[guid]
                ?: 0L
            entries += RankedServer(guid, profile, delay)
        }
        healthy.forEach { add(it, null) }
        candidates.forEach { add(it.guid, it.profile) }

        val top = HealthyRanking.top(entries, POOL_SIZE)
        if (top.isEmpty()) return 0

        if (MmkvManager.decodeSubscription(HEALTHY_GROUP_ID) == null) {
            MmkvManager.encodeSubscription(
                HEALTHY_GROUP_ID,
                SubscriptionItem(remarks = HEALTHY_GROUP_NAME, enabled = true)
            )
        }

        // New profiles are inserted at the head of the list, so insert slowest first.
        val profiles = LinkedHashMap<String, ProfileItem>()
        val delays = HashMap<String, Long>()
        top.asReversed().forEach { ranked ->
            val guid = Utils.getUuid()
            profiles[guid] = ranked.profile.copy(
                subscriptionId = HEALTHY_GROUP_ID,
                addedTime = System.currentTimeMillis()
            )
            delays[guid] = ranked.delayMillis
        }
        MmkvManager.saveServerProfiles(profiles, emptyMap(), HEALTHY_GROUP_ID, append = false)
        delays.forEach { (guid, delay) -> MmkvManager.encodeServerTestDelayMillis(guid, delay) }
        try {
            AngConfigManager.sortByTestResultsForSub(HEALTHY_GROUP_ID)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "HealthyConnect: sorting the Healthy group failed", e)
        }

        _refreshTick.update { it + 1 }
        _selectionTick.update { it + 1 }
        return top.size
    }
}
