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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.v2ray.ang.dto.entities.ServersCache
import com.v2ray.ang.ui.mobile.main.TrafficStatsUiState

@Composable
fun HomeScreen(
    isRunning: Boolean,
    isTesting: Boolean,
    isRefreshing: Boolean,
    hasInternet: Boolean,
    trafficStats: TrafficStatsUiState,
    servers: List<ServersCache>,
    selectedGuid: String?,
    onMainButtonClick: () -> Unit,
    onSelectServer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val refreshingWithoutConnection = isRefreshing && !isRunning
    val buttonLabel = when {
        !hasInternet && isRunning -> "INTERNET LOST"
        !hasInternet -> "NO INTERNET"
        refreshingWithoutConnection -> "STOP REFRESH"
        isRunning -> "CONNECTED"
        else -> "CONNECT"
    }
    val headline = when {
        !hasInternet && isRunning -> "Internet connection lost"
        !hasInternet -> "No internet connection"
        refreshingWithoutConnection -> "Refreshing Healthy servers"
        isRunning -> "You’re protected"
        isTesting -> "Checking connection"
        else -> "Ready to connect"
    }
    val buttonColor = when {
        !hasInternet -> MaterialTheme.colorScheme.errorContainer
        isRunning -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val buttonTextColor = when {
        !hasInternet -> MaterialTheme.colorScheme.onErrorContainer
        isRunning -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    val selectedServer = servers.firstOrNull { it.guid == selectedGuid }
    val testedCount = servers.count { it.testDelayMillis > 0L }
    var showServerPicker by remember { mutableStateOf(false) }
    val topServers = remember(servers) {
        servers.asSequence()
            .filter { it.testDelayMillis > 0L }
            .sortedBy { it.testDelayMillis }
            .take(5)
            .toList()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "HEALTHY MANAGER",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = headline,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = "Choose a tested server, then connect manually",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(24.dp))

        Box(modifier = Modifier.size(236.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(204.dp)
                    .clip(CircleShape)
                    .background(buttonColor)
                    .clickable(
                        enabled = isRunning || hasInternet,
                        onClick = onMainButtonClick
                    )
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
                    if (refreshingWithoutConnection) {
                        Spacer(Modifier.size(4.dp))
                        Text(
                            text = "Tap to stop",
                            color = buttonTextColor,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    } else if (isRunning && hasInternet) {
                        Spacer(Modifier.size(4.dp))
                        Text(
                            text = "Tap to disconnect",
                            color = buttonTextColor,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            if (refreshingWithoutConnection) {
                CircularProgressIndicator(
                    modifier = Modifier.size(232.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                )
            }
        }

        Spacer(Modifier.size(22.dp))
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
                        text = selectedServer?.profile?.remarks?.ifBlank { "Server not selected" }
                            ?: "Server not selected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.size(12.dp))
                    Text(
                        text = selectedServer?.testDelayMillis
                            ?.takeIf { it > 0L }
                            ?.let { "$it ms" } ?: "— ms",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    HomeMetric(
                        title = "↑ UPLOAD SPEED",
                        value = formatSpeed(trafficStats.uploadBytesPerSecond),
                        modifier = Modifier.weight(1f),
                    )
                    HomeMetric(
                        title = "↓ DOWNLOAD SPEED",
                        value = formatSpeed(trafficStats.downloadBytesPerSecond),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    HomeMetric(
                        title = "↑ UPLOADED",
                        value = formatTrafficBytes(trafficStats.uploadedBytes),
                        modifier = Modifier.weight(1f),
                    )
                    HomeMetric(
                        title = "↓ DOWNLOADED",
                        value = formatTrafficBytes(trafficStats.downloadedBytes),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    HomeMetric(
                        title = "AVAILABLE SERVERS",
                        value = servers.size.toString(),
                        modifier = Modifier.weight(1f),
                    )
                    HomeMetric(
                        title = "TESTED SERVERS",
                        value = testedCount.toString(),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (isRefreshing) {
                    Text(
                        text = "Healthy server refresh is in progress",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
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
        AlertDialog(
            onDismissRequest = { showServerPicker = false },
            title = { Text("Choose a server") },
            text = {
                if (topServers.isEmpty()) {
                    Text("No tested servers are available yet. Run a server test first.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        topServers.forEachIndexed { index, server ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        showServerPicker = false
                                        onSelectServer(server.guid)
                                    },
                                color = if (server.guid == selectedGuid) {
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
                                        text = "${index + 1}. ${server.profile.remarks.ifBlank { "Server" }}",
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = "${server.testDelayMillis} ms",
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
private fun HomeMetric(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}


private fun formatSpeed(bytesPerSecond: Long): String =
    "${formatTrafficBytes(bytesPerSecond)}/s"

private fun formatTrafficBytes(bytes: Long): String {
    if (bytes < 1_024L) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = -1
    do {
        value /= 1_024.0
        unit++
    } while (value >= 1_024.0 && unit < units.lastIndex)
    return String.format(java.util.Locale.ROOT, "%.1f %s", value, units[unit])
}
