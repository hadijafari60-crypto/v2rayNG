package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.v2ray.ang.R
import com.v2ray.ang.dto.TrafficStats
import com.v2ray.ang.manager.HealthyManager
import java.util.Locale

@Composable
fun HealthyDashboardCard(
    state: HealthyManager.State,
    traffic: TrafficStats,
    connectionStatus: String,
    selectedServerName: String,
    isRunning: Boolean,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.healthy_dashboard_connection), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (isRunning) stringResource(R.string.healthy_dashboard_connected) else connectionStatus,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isRunning) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                selectedServerName.ifBlank { stringResource(R.string.healthy_dashboard_no_server) },
                style = MaterialTheme.typography.bodyMedium,
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.healthy_dashboard_pool), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.healthy_dashboard_pool_count, state.healthyCount), style = MaterialTheme.typography.labelLarge)
            }
            LinearProgressIndicator(
                progress = (state.healthyCount / 50f).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    when {
                        state.phase == HealthyManager.Phase.IDLE ->
                            stringResource(R.string.healthy_dashboard_ready)
                        state.phase == HealthyManager.Phase.FAILED ->
                            stringResource(R.string.healthy_dashboard_update_failed)
                        state.subscriptionUpdateFinished ->
                            stringResource(R.string.healthy_dashboard_subscriptions_updated)
                        else -> stringResource(R.string.healthy_dashboard_updating_subscriptions)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    if (state.phase == HealthyManager.Phase.IDLE) {
                        stringResource(R.string.healthy_dashboard_test_not_started)
                    } else {
                        stringResource(R.string.healthy_dashboard_tested, state.testedCount, state.totalCount)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            LinearProgressIndicator(
                progress = state.progress,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TrafficMetric(
                    label = stringResource(R.string.healthy_dashboard_download),
                    value = formatRate(traffic.downloadBytesPerSecond),
                    modifier = Modifier.weight(1f),
                )
                TrafficMetric(
                    label = stringResource(R.string.healthy_dashboard_upload),
                    value = formatRate(traffic.uploadBytesPerSecond),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TrafficMetric(
                    label = stringResource(R.string.healthy_dashboard_downloaded),
                    value = formatBytes(traffic.downloadedBytes),
                    modifier = Modifier.weight(1f),
                )
                TrafficMetric(
                    label = stringResource(R.string.healthy_dashboard_uploaded),
                    value = formatBytes(traffic.uploadedBytes),
                    modifier = Modifier.weight(1f),
                )
            }

            state.error?.let { error ->
                val message = when (error) {
                    HealthyManager.ERROR_NO_INTERNET -> stringResource(R.string.healthy_dashboard_no_internet)
                    HealthyManager.ERROR_NO_HEALTHY_SERVERS -> stringResource(R.string.healthy_dashboard_no_healthy_servers)
                    else -> error
                }
                Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun TrafficMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatRate(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)} /s"

private fun formatBytes(bytes: Long): String {
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.coerceAtLeast(0L).toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
}
