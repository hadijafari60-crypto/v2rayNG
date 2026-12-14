package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.mobile.main.MainAction
import com.v2ray.ang.ui.mobile.main.MainStatus
import com.v2ray.ang.vm.MainViewModel
import java.util.Locale

private const val HEALTHY_ID = "healthy_pool_group"
private const val VERIFIED_ID = "verified_pool_group"

private data class HomeServer(
    val guid: String, val name: String, val address: String, val latency: Long,
    val speed: Double, val stability: Double, val ttfb: Long, val testedAt: Long,
)

private fun readHomeServer(guid: String?): HomeServer? {
    if (guid.isNullOrBlank()) return null
    val profile = MmkvManager.decodeServerConfig(guid) ?: return null
    val info = MmkvManager.decodeServerAffiliationInfo(guid)
    val host = profile.server.orEmpty()
    val port = profile.serverPort.orEmpty()
    val address = if (host.isBlank()) "Address unavailable" else if (port.isBlank()) host else host + ":" + port
    return HomeServer(guid, profile.remarks.ifBlank { "Server" }, address,
        info?.testDelayMillis ?: 0L, info?.downloadSpeedMbps ?: 0.0,
        info?.downloadStability ?: 0.0, info?.downloadTtfbMillis ?: 0L,
        info?.downloadTestedAt ?: 0L)
}

private fun readVerified(): List<HomeServer> =
    MmkvManager.decodeServerList(VERIFIED_ID).distinct().mapNotNull { guid ->
        val s = readHomeServer(guid) ?: return@mapNotNull null
        if (s.latency <= 0L || s.testedAt <= 0L || s.speed < 5.0 || s.stability < 0.70) null else s
    }.sortedWith(compareByDescending<HomeServer> { it.speed }.thenByDescending { it.stability }
        .thenBy { it.ttfb }.thenBy { it.latency }.thenBy { it.guid })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    mainViewModel: MainViewModel,
    onAction: (MainAction) -> Unit,
    onOpenServers: () -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    val state by mainViewModel.uiState.collectAsStateWithLifecycle()
    val loading by mainViewModel.isLoading.collectAsStateWithLifecycle()
    val server = remember(state.selectedGuid, state.groups, state.status, loading) { readHomeServer(state.selectedGuid) }
    val verified = remember(state.groups, state.status, loading) { readVerified() }
    val healthyCount = remember(state.groups, state.status, loading) {
        MmkvManager.decodeServerList(HEALTHY_ID).distinct().count {
            (MmkvManager.decodeServerAffiliationInfo(it)?.testDelayMillis ?: 0L) > 0L
        }
    }
    var picker by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Row { Text("Healthy", fontWeight = FontWeight.Bold); Text(" Manager", color = MaterialTheme.colorScheme.primary) } },
            actions = {
                TextButton(onClick = onOpenServers) { Text("Servers") }
                TextButton(onClick = { onNavigate(MainDestination.Subscriptions) }) { Text("Subscriptions") }
                IconButton(onClick = { onNavigate(MainDestination.Settings) }) {
                    Icon(Icons.Default.Settings, contentDescription = "Settings")
                }
            }
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val connecting = loading && !state.isRunning
            Surface(
                modifier = Modifier.size(184.dp), shape = CircleShape,
                color = if (state.isRunning) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                onClick = { if (!loading) onAction(MainAction.ToggleService) }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (connecting) CircularProgressIndicator(Modifier.size(64.dp))
                    else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (state.isRunning) "CONNECTED" else "CONNECT",
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
                        Text(if (state.isRunning) "Tap to disconnect" else "Tap to connect",
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Text(if (state.isRunning) "Connected" else if (connecting) "Preparing connection" else "Disconnected",
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(if (state.isRunning) "VPN connection is active"
                else if (server == null) "Add a server or update a subscription to begin"
                else "Ready to connect to the selected server",
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            Card(Modifier.fillMaxWidth().clickable { picker = true }) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("SELECTED SERVER", color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Text("Change", color = MaterialTheme.colorScheme.primary)
                    }
                    Text(server?.name ?: "No server selected", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(server?.address ?: "Import a configuration or subscription",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        HomeMetric("Latency", server?.latency?.takeIf { it > 0 }?.let { it.toString() + " ms" } ?: "—")
                        HomeMetric("Speed", server?.takeIf { it.testedAt > 0 }?.let {
                            String.format(Locale.ROOT, "%.1f Mbps", it.speed)
                        } ?: "Not tested")
                        HomeMetric("Stability", server?.takeIf { it.testedAt > 0 }?.let {
                            String.format(Locale.ROOT, "%.0f%%", it.stability * 100)
                        } ?: "—")
                    }
                    if (server != null && server.ttfb > 0) {
                        Text("Average TTFB: " + server.ttfb + " ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("SERVER POOLS", color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text("Healthy discovery · Verified qualification",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(verified.size.toString() + "/10", style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        HomeMetric("Healthy", healthyCount.toString())
                        HomeMetric("Verified", verified.size.toString())
                        HomeMetric("Picker", verified.take(5).size.toString() + "/5")
                        HomeMetric("Backups", (verified.size - 5).coerceIn(0, 5).toString())
                    }
                    Text(if (verified.isEmpty())
                        "No server has passed the Verified deep-download qualification yet."
                    else "The picker uses the five highest-ranked qualified servers; the rest are reserved as backups.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { onAction(MainAction.BuildVerifiedPool) },
                        enabled = !loading, modifier = Modifier.fillMaxWidth()) {
                        Text(if (verified.isEmpty()) "Deep Test Healthy → Verified" else "Build / refresh Verified pool")
                    }
                    OutlinedButton(onClick = { onAction(MainAction.ManualVerifiedTest) },
                        enabled = !loading && verified.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                        Text("Manual deep test · up to 10 servers")
                    }
                }
            }
            if (state.status is MainStatus.ConnectionTest) {
                Text(mainViewModel.formatStatus(state.status), style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (picker) {
        AlertDialog(
            onDismissRequest = { picker = false }, title = { Text("Choose a Verified server") },
            text = {
                if (verified.isEmpty()) Text("No qualified Verified servers are available. Build the pool first.")
                else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    verified.take(5).forEachIndexed { index, item ->
                        Card(Modifier.fillMaxWidth().clickable {
                            picker = false
                            onAction(MainAction.SelectServer(item.guid))
                        }, colors = CardDefaults.cardColors(
                            containerColor = if (item.guid == state.selectedGuid) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow
                        )) {
                            Column(Modifier.padding(12.dp)) {
                                Text((index + 1).toString() + ". " + item.name, fontWeight = FontWeight.SemiBold)
                                Text(String.format(Locale.ROOT, "%.1f Mbps · %.0f%% · %d ms",
                                    item.speed, item.stability * 100, item.latency),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker = false }) { Text("Close") } },
            dismissButton = {
                if (verified.isEmpty()) TextButton(onClick = {
                    picker = false
                    onAction(MainAction.BuildVerifiedPool)
                }) { Text("Build pool") }
            }
        )
    }
}

@Composable
private fun HomeMetric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
