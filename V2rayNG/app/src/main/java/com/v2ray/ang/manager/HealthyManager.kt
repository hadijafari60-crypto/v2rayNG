package com.v2ray.ang.manager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.selects.select

/**
 * Coordinates automatic server selection and Healthy-pool maintenance.
 *
 * The manager owns policy and job lifetimes only. Android services, subscription storage,
 * profile persistence and connection startup remain owned by their existing app components and
 * are supplied through [Ports].
 *
 * A selection job may be replaced by another Connect press; the maintenance job is deliberately
 * independent and is never cancelled by that replacement. Manual selection advances the same
 * generation used by automatic selection, preventing late probe/refresh results from taking over.
 */
class HealthyManager(
    private val scope: CoroutineScope,
    private val ports: Ports,
    private val config: Config = Config(),
) {
    interface Ports {
        suspend fun healthyServerGuids(): List<String>
        suspend fun allServerGuids(): List<String>
        suspend fun hasInternetConnectivity(): Boolean = true
        suspend fun refreshSubscriptions()
        suspend fun testServers(
            guids: List<String>,
            onResult: (guid: String, delayMillis: Long) -> Unit,
        )
        suspend fun sortByTestResults()
        suspend fun saveHealthyServerGuids(guids: List<String>)
        suspend fun disconnect()
        suspend fun connect(guid: String)
        suspend fun selectManually(guid: String)
    }

    data class Config(
        val targetPoolSize: Int = 50,
        val minimumEarlyResults: Int = 3,
    ) {
        init {
            require(targetPoolSize > 0)
            require(minimumEarlyResults > 0)
        }
    }

    enum class Phase {
        IDLE,
        DISCONNECTING,
        TESTING_HEALTHY,
        UPDATING_SUBSCRIPTIONS,
        TESTING_SERVERS,
        CONNECTING,
        READY,
        FAILED,
    }

    data class State(
        val phase: Phase = Phase.IDLE,
        val testedCount: Int = 0,
        val totalCount: Int = 0,
        val healthyCount: Int = 0,
        val selectedGuid: String? = null,
        val subscriptionUpdateFinished: Boolean = false,
        val error: String? = null,
    ) {
        val progress: Float
            get() = if (totalCount <= 0) 0f else (testedCount.toFloat() / totalCount).coerceIn(0f, 1f)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val resultLock = Any()
    private val testedResults = linkedMapOf<String, Long>()
    private val resultsFlow = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val maintenanceFinished = MutableStateFlow(false)
    private val healthyTestsFinished = MutableStateFlow(false)
    private val connectionMutex = Mutex()

    private var selectionGeneration = 0L
    private var manualSelectionGuid: String? = null
    private var selectionJob: Job? = null
    private var maintenanceJob: Job? = null
    private var closed = false

    /** Repeated calls replace selection only; an active maintenance run is retained. */
    fun connect() {
        val (generation, manualGuid) = synchronized(this) {
            if (closed) return
            ++selectionGeneration to manualSelectionGuid
        }
        selectionJob?.cancel()
        selectionJob = scope.launch {
            try {
                _state.update { it.copy(phase = Phase.DISCONNECTING, error = null, selectedGuid = null) }
                connectionMutex.withLock {
                    if (isCurrentSelection(generation)) ports.disconnect()
                }
                if (!manualGuid.isNullOrBlank()) {
                    connectAutomatically(generation, manualGuid)
                    return@launch
                }

                val healthy = ports.healthyServerGuids().distinct()
                ensureMaintenance(healthy)

                if (healthy.isNotEmpty()) {
                    _state.update { current ->
                        if (current.phase == Phase.FAILED) current
                        else current.copy(phase = Phase.TESTING_HEALTHY, totalCount = healthy.size)
                    }
                    healthyTestsFinished.first { it }
                    val healthySet = healthy.toHashSet()
                    val best = rankCandidates(resultsFlow.value.filterKeys(healthySet::contains), 1).firstOrNull()
                    if (best != null) connectAutomatically(generation, best)
                    else awaitEarlyMaintenanceResult(generation)
                } else {
                    awaitEarlyMaintenanceResult(generation)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isCurrentSelection(generation)) {
                    _state.update { it.copy(phase = Phase.FAILED, error = error.message ?: error.javaClass.simpleName) }
                }
            }
        }
    }

    /** Manual selection immediately supersedes every pending automatic selection. */
    fun selectManually(guid: String) {
        if (guid.isBlank()) return
        val generation = synchronized(this) {
            if (closed) return
            manualSelectionGuid = guid
            ++selectionGeneration
        }
        selectionJob?.cancel()
        selectionJob = scope.launch {
            try {
                connectionMutex.withLock {
                    if (!isCurrentSelection(generation)) return@withLock
                    ports.selectManually(guid)
                    _state.update { it.copy(phase = Phase.CONNECTING, selectedGuid = guid, error = null) }
                    ports.connect(guid)
                    if (isCurrentSelection(generation)) {
                        _state.update { it.copy(phase = Phase.READY, selectedGuid = guid) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isCurrentSelection(generation)) {
                    _state.update { it.copy(phase = Phase.FAILED, error = error.message ?: error.javaClass.simpleName) }
                }
            }
        }
    }

    /** Requests pool maintenance without changing the current connection selection. */
    fun refresh() {
        scope.launch {
            ensureMaintenance(ports.healthyServerGuids().distinct())
        }
    }

    /** Stops manager-owned work when its lifecycle owner is permanently cleared. */
    fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
            selectionGeneration++
        }
        selectionJob?.cancel()
        maintenanceJob?.cancel()
    }

    private fun ensureMaintenance(existingHealthy: List<String>) {
        synchronized(this) {
            if (closed || maintenanceJob?.isActive == true) return
            maintenanceFinished.value = false
            healthyTestsFinished.value = false
            synchronized(resultLock) {
                testedResults.clear()
                resultsFlow.value = emptyMap()
            }
            maintenanceJob = scope.launch {
                try {
                    _state.update {
                        it.copy(
                            phase = if (existingHealthy.isEmpty()) Phase.UPDATING_SUBSCRIPTIONS else Phase.TESTING_HEALTHY,
                            testedCount = 0,
                            totalCount = existingHealthy.size,
                            healthyCount = existingHealthy.size,
                            subscriptionUpdateFinished = false,
                            error = null,
                        )
                    }

                    if (!ports.hasInternetConnectivity()) {
                        _state.update { it.copy(phase = Phase.FAILED, error = ERROR_NO_INTERNET) }
                        return@launch
                    }

                    coroutineScope {
                        val healthyTestJob = async {
                            try {
                                if (existingHealthy.isNotEmpty()) {
                                    ports.testServers(existingHealthy) { guid, delay ->
                                        recordResult(guid, delay)
                                        _state.update { current ->
                                            current.copy(
                                                testedCount = (current.testedCount + 1)
                                                    .coerceAtMost(current.totalCount),
                                            )
                                        }
                                    }
                                }
                            } finally {
                                healthyTestsFinished.value = true
                            }
                        }

                        val subscriptionAndOtherTestsJob = async {
                            ports.refreshSubscriptions()
                            _state.update {
                                it.copy(
                                    subscriptionUpdateFinished = true,
                                    phase = Phase.TESTING_SERVERS,
                                )
                            }

                            val all = ports.allServerGuids().distinct()
                            val healthySet = existingHealthy.toHashSet()
                            val testTargets = if (healthySet.isEmpty()) all
                            else all.filterNot(healthySet::contains)
                            _state.update {
                                it.copy(totalCount = existingHealthy.size + testTargets.size)
                            }

                            if (testTargets.isNotEmpty()) {
                                ports.testServers(testTargets) { guid, delay ->
                                    recordResult(guid, delay)
                                    _state.update { current ->
                                        current.copy(
                                            testedCount = (current.testedCount + 1)
                                                .coerceAtMost(current.totalCount),
                                        )
                                    }
                                }
                            }
                        }

                        healthyTestJob.await()
                        subscriptionAndOtherTestsJob.await()
                    }

                    if (!ports.hasInternetConnectivity()) {
                        _state.update { it.copy(phase = Phase.FAILED, error = ERROR_NO_INTERNET) }
                        return@launch
                    }

                    val merged = synchronized(resultLock) { testedResults.toMap() }
                    val top = rankCandidates(merged, config.targetPoolSize)
                    if (top.isEmpty()) {
                        _state.update { it.copy(phase = Phase.FAILED, healthyCount = 0, error = ERROR_NO_HEALTHY_SERVERS) }
                        return@launch
                    }
                    ports.sortByTestResults()
                    ports.saveHealthyServerGuids(top)
                    _state.update {
                        it.copy(
                            phase = Phase.READY,
                            healthyCount = top.size,
                            testedCount = it.totalCount.coerceAtLeast(it.testedCount),
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _state.update {
                        it.copy(phase = Phase.FAILED, error = error.message ?: error.javaClass.simpleName)
                    }
                } finally {
                    healthyTestsFinished.value = true
                    maintenanceFinished.value = true
                }
            }
        }
    }

    private suspend fun awaitEarlyMaintenanceResult(generation: Long) {
        coroutineScope {
            val resultWait = async {
                resultsFlow.first { values ->
                    values.count { it.value > 0L } >= config.minimumEarlyResults
                }
            }
            val finishWait = async { maintenanceFinished.first { it } }
            try {
                select<Unit> {
                    resultWait.onAwait { }
                    finishWait.onAwait { }
                }
            } finally {
                resultWait.cancel()
                finishWait.cancel()
            }
        }
        val best = rankCandidates(resultsFlow.value, 1).firstOrNull()
        if (best != null) connectAutomatically(generation, best)
    }

    private fun recordResult(guid: String, delayMillis: Long) {
        if (guid.isBlank()) return
        val successfulCount = synchronized(resultLock) {
            testedResults[guid] = delayMillis
            resultsFlow.value = testedResults.toMap()
            testedResults.values.count { it > 0L }.coerceAtMost(config.targetPoolSize)
        }
        _state.update { it.copy(healthyCount = successfulCount) }
    }

    private suspend fun connectAutomatically(generation: Long, guid: String) {
        connectionMutex.withLock {
            if (!isCurrentSelection(generation)) return
            _state.update { it.copy(phase = Phase.CONNECTING, selectedGuid = guid) }
            ports.connect(guid)
            if (isCurrentSelection(generation)) {
                _state.update { it.copy(phase = Phase.READY, selectedGuid = guid) }
            }
        }
    }

    private fun isCurrentSelection(generation: Long): Boolean =
        synchronized(this) { !closed && selectionGeneration == generation }

    companion object {
        const val ERROR_NO_INTERNET = "NO_VALIDATED_INTERNET"
        const val ERROR_NO_HEALTHY_SERVERS = "NO_HEALTHY_SERVERS"

        /** Returns only successful probes, fastest first, with stable GUID tie-breaking. */
        internal fun rankCandidates(
            results: Map<String, Long>,
            limit: Int,
        ): List<String> = results.asSequence()
            .filter { (guid, delay) -> guid.isNotBlank() && delay > 0L }
            .sortedWith(compareBy<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(limit.coerceAtLeast(0))
            .map { it.key }
            .toList()
    }
}
