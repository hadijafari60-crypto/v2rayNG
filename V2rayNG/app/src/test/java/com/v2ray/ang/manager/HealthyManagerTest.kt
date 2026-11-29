package com.v2ray.ang.manager

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicReference

class HealthyManagerTest {

    @Test
    fun rankCandidates_ignoresFailedAndZeroResults() {
        val ranked = HealthyManager.rankCandidates(
            mapOf(
                "slow" to 900L,
                "fast" to 120L,
                "timeout" to -1L,
                "untested" to 0L,
                "middle" to 450L,
            ),
            10,
        )

        assertEquals(listOf("fast", "middle", "slow"), ranked)
    }

    @Test
    fun rankCandidates_capsPoolAndUsesGuidAsStableTieBreaker() {
        val ranked = HealthyManager.rankCandidates(
            mapOf("z" to 100L, "b" to 100L, "a" to 80L, "c" to 200L),
            3,
        )

        assertEquals(listOf("a", "b", "z"), ranked)
    }

    @Test
    fun rankCandidates_handlesEmptyAndNonPositiveLimit() {
        assertEquals(emptyList<String>(), HealthyManager.rankCandidates(emptyMap(), 50))
        assertEquals(emptyList<String>(), HealthyManager.rankCandidates(mapOf("a" to 1L), 0))
    }

    @Test
    fun manualSelectionWinsOverLateHealthyProbeResult() = runBlocking {
        val callback = AtomicReference<((String, Long) -> Unit)?>(null)
        val testStarted = CompletableDeferred<Unit>()
        val connected = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val ports = FakePorts(
            healthy = listOf("healthy"),
            testAction = { _, onResult ->
                callback.set(onResult)
                testStarted.complete(Unit)
                awaitCancellation()
            },
            connectAction = { connected += it },
        )
        val manager = HealthyManager(scope, ports)

        manager.connect()
        withTimeout(1_000) { testStarted.await() }
        manager.selectManually("manual-choice")
        callback.get()?.invoke("healthy", 1L)

        assertEquals(listOf("manual-choice"), connected)
        manager.close()
        scope.cancel()
    }

    @Test
    fun repeatedConnectDoesNotCancelOrDuplicatePoolMaintenance() = runBlocking {
        val updateGate = CompletableDeferred<Unit>()
        var updateCount = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val ports = FakePorts(
            all = listOf("fast"),
            refresh = {
                updateCount++
                updateGate.await()
            },
            testAction = { guids, onResult -> guids.forEach { onResult(it, 100L) } },
        )
        val manager = HealthyManager(scope, ports)

        manager.connect()
        manager.connect()
        assertEquals(1, updateCount)

        updateGate.complete(Unit)
        withTimeout(1_000) { manager.state.first { it.phase == HealthyManager.Phase.READY } }
        assertEquals(1, updateCount)

        manager.close()
        scope.cancel()
    }

    @Test
    fun noValidatedInternetSkipsServerTestsAndDoesNotReplacePool() = runBlocking {
        var testCount = 0
        var saveCount = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val ports = FakePorts(
            healthy = listOf("existing"),
            internetAvailable = false,
            testAction = { _, _ -> testCount++ },
            saveAction = { saveCount++ },
        )
        val manager = HealthyManager(scope, ports)

        manager.connect()
        withTimeout(1_000) { manager.state.first { it.phase == HealthyManager.Phase.FAILED } }

        assertEquals(HealthyManager.ERROR_NO_INTERNET, manager.state.value.error)
        assertEquals(0, testCount)
        assertEquals(0, saveCount)

        manager.close()
        scope.cancel()
    }

    private class FakePorts(
        private val healthy: List<String> = emptyList(),
        private val all: List<String> = emptyList(),
        private val refresh: suspend () -> Unit = {},
        private val testAction: suspend (List<String>, (String, Long) -> Unit) -> Unit = { _, _ -> },
        private val connectAction: suspend (String) -> Unit = {},
        private val internetAvailable: Boolean = true,
        private val saveAction: suspend (List<String>) -> Unit = {},
    ) : HealthyManager.Ports {
        override suspend fun healthyServerGuids() = healthy
        override suspend fun allServerGuids() = all
        override suspend fun hasInternetConnectivity() = internetAvailable
        override suspend fun refreshSubscriptions() = refresh()
        override suspend fun testServers(
            guids: List<String>,
            onResult: (guid: String, delayMillis: Long) -> Unit,
        ) = testAction.invoke(guids, onResult)
        override suspend fun sortByTestResults() = Unit
        override suspend fun saveHealthyServerGuids(guids: List<String>) = saveAction(guids)
        override suspend fun disconnect() = Unit
        override suspend fun connect(guid: String) = connectAction.invoke(guid)
        override suspend fun selectManually(guid: String) = Unit
    }
}
