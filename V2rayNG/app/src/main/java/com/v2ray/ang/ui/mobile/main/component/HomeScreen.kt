package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.dto.TrafficStatsUiState
import com.v2ray.ang.extension.toSpeedString
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.healthy.HealthyConnect
import com.v2ray.ang.healthy.HealthyStage
import com.v2ray.ang.healthy.HealthyState

/** What the home screen shows about the selected server. */
data class HomeServerInfo(
    val remarks: String,
    val address: String,
    val delayMillis: Long,
)

/** A Healthy server offered by the "change server" dialog. */
data class HomePickItem(
    val guid: String,
    val remarks: String,
    val delayMillis: Long,
)

/** Reads the selected server straight from storage so the screen never shows a stale name. */
fun loadHomeServerInfo(guid: String?): HomeServerInfo? {
    if (guid.isNullOrBlank()) return null
    val profile = MmkvManager.decodeServerConfig(guid) ?: return null
    val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
    val address = profile.server?.takeIf { it.isNotBlank() }
        ?.let { host -> profile.serverPort?.takeIf { it.isNotBlank() }?.let { "$host:$it" } ?: host }
        .orEmpty()
    return HomeServerInfo(
        remarks = profile.remarks,
        address = address,
        delayMillis = delay,
    )
}

/**
 * The fastest tested servers of the Healthy group, read from storage (not from the list cache of
 * the server screens) so the dialog always shows the latest stored speeds.
 */
fun loadHealthyTop(limit: Int): List<HomePickItem> =
    MmkvManager.decodeServerList(HealthyConnect.HEALTHY_GROUP_ID)
        .mapNotNull { guid ->
            val delay = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
            if (delay <= 0L) return@mapNotNull null
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            HomePickItem(guid, profile.remarks, delay)
        }
        .sortedBy { it.delayMillis }
        .take(limit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTopBar(
    onMenuClick: () -> Unit,
    onOpenServers: () -> Unit,
) {
    TopAppBar(
        title = { Text("HEALTHY MANAGER", fontWeight = FontWeight.Bold) },
        navigationIcon = {
            IconButton(onClick = onMenuClick) {
                Icon(
                    painterResource(R.drawable.ic_menu_24dp),
                    contentDescription = stringResource(R.string.acc_open_menu)
                )
            }
        },
        actions = {
            TextButton(onClick = onOpenServers) { Text("SERVERS") }
        },
    )
}

@Composable
fun HomeScreen(
    isRunning: Boolean,
    healthyState: HealthyState,
    trafficStats: TrafficStatsUiState,
    server: HomeServerInfo?,
    selectedGuid: String?,
    onMainButtonClick: () -> Unit,
    onSelectServer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val connecting = healthyState.selecting && !isRunning
    val buttonLabel = when {
        isRunning -> "CONNECTED"
        connecting -> "CONNECTING"
        else -> "CONNECT"
    }
    val headline = when {
        isRunning -> "You’re protected"
        connecting -> "Preparing your connection"
        else -> "Ready to connect"
    }
    val buttonColor = if (isRunning) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val buttonTextColor = if (isRunning) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    var showServerPicker by remember { mutableStateOf(false) }
    val maintenanceRunning = healthyState.stage == HealthyStage.UPDATING_SUBSCRIPTIONS ||
            healthyState.stage == HealthyStage.TESTING_HEALTHY ||
            healthyState.stage == HealthyStage.TESTING_SERVERS

    // Live delay of the connected server wins over the stored test result.
    val shownDelay = healthyState.liveDelayMillis.takeIf { isRunning && it > 0L }
        ?: server?.delayMillis?.takeIf { it > 0L }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = headline,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = "A faster connection, chosen automatically",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(24.dp))

        Box(
            modifier = Modifier.size(236.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(204.dp)
                    .clip(CircleShape)
                    .background(buttonColor)
                    .clickable(onClick = onMainButtonClick)
                    .semantics { contentDescription = buttonLabel },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = buttonLabel,
                        color = buttonTextColor,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (isRunning || connecting) {
                        Spacer(Modifier.size(4.dp))
                        Text(
                            text = if (isRunning) "Tap to disconnect" else "Tap to cancel",
                            color = buttonTextColor,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            if (connecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(232.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                )
            }
        }

        Spacer(Modifier.size(16.dp))
        BackgroundStatus(healthyState, maintenanceRunning)

        Spacer(Modifier.size(18.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "CURRENT SERVER",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = server?.remarks?.ifBlank { "Server" } ?: "Server not selected",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.size(12.dp))
                        Text(
                            text = shownDelay?.let { "$it ms" } ?: "— ms",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (!server?.address.isNullOrBlank()) {
                        Text(
                            text = server?.address.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    TrafficMetric(
                        title = "↑ UPLOAD SPEED",
                        value = trafficStats.uploadBytesPerSecond.toSpeedString(),
                        accent = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f),
                    )
                    TrafficMetric(
                        title = "↓ DOWNLOAD SPEED",
                        value = trafficStats.downloadBytesPerSecond.toSpeedString(),
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    TrafficMetric(
                        title = "↑ UPLOADED",
                        value = formatTrafficBytes(trafficStats.uploadedBytes),
                        accent = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f),
                    )
                    TrafficMetric(
                        title = "↓ DOWNLOADED",
                        value = formatTrafficBytes(trafficStats.downloadedBytes),
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedButton(
                    onClick = { showServerPicker = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("CHANGE SERVER")
                }
            }
        }
    }

    if (showServerPicker) {
        // Read when the dialog opens and whenever the test progress changes.
        val topServers = remember(healthyState.testedCount, healthyState.poolCount, selectedGuid) {
            loadHealthyTop(5)
        }
        AlertDialog(
            onDismissRequest = { showServerPicker = false },
            title = { Text("Choose a server") },
            text = {
                if (topServers.isEmpty()) {
                    Text("The Healthy group has no tested server yet. Press CONNECT once to build it.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        topServers.forEachIndexed { index, item ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        showServerPicker = false
                                        onSelectServer(item.guid)
                                    },
                                color = if (item.guid == selectedGuid) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${index + 1}. ${item.remarks.ifBlank { "Server" }}",
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = "${item.delayMillis} ms",
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showServerPicker = false }) { Text("CLOSE") }
            },
        )
    }
}

@Composable
private fun BackgroundStatus(state: HealthyState, maintenanceRunning: Boolean) {
    val line = when (state.stage) {
        HealthyStage.UPDATING_SUBSCRIPTIONS -> "Updating subscriptions…"
        HealthyStage.TESTING_HEALTHY -> "Testing Healthy servers…"
        HealthyStage.TESTING_SERVERS -> "Testing servers ${state.testedCount}/${state.totalCount}"
        HealthyStage.DONE -> "Healthy group is up to date"
        HealthyStage.FAILED -> "Background update finished with problems"
        HealthyStage.IDLE -> null
    }
    val error = when (state.error) {
        null -> null
        HealthyConnect.ERROR_NO_SERVER -> "No working server found yet"
        HealthyConnect.ERROR_NO_HEALTHY -> "No working server was found; the Healthy group was left unchanged"
        HealthyConnect.ERROR_NEEDS_UI -> "Allow the VPN permission to connect"
        else -> state.error
    }
    if (line == null && error == null && state.poolCount == 0 && state.notice == null) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (line != null) {
            Text(
                text = line,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (maintenanceRunning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (state.poolCount > 0) {
            Text(
                text = "Healthy group: ${state.poolCount}/${HealthyConnect.POOL_SIZE}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (state.notice != null) {
            Text(
                text = state.notice,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
                textAlign = TextAlign.Center,
            )
        }
        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun TrafficMetric(
    title: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun formatTrafficBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = -1
    do {
        value /= 1024.0
        unit++
    } while (value >= 1024.0 && unit < units.lastIndex)
    return String.format(java.util.Locale.ROOT, "%.1f %s", value, units[unit])
}
