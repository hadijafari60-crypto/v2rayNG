package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.dto.TrafficStatsUiState
import com.v2ray.ang.extension.toSpeedString
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.healthy.HealthyConnect
import com.v2ray.ang.healthy.HealthyStage
import com.v2ray.ang.healthy.HealthyState
import kotlin.math.PI
import kotlin.math.sin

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
        title = { Text("Healthy Manager", fontWeight = FontWeight.Bold) },
        navigationIcon = {
            IconButton(onClick = onMenuClick) {
                Icon(
                    painterResource(R.drawable.ic_menu_24dp),
                    contentDescription = stringResource(R.string.acc_open_menu)
                )
            }
        },
        actions = {
            TextButton(onClick = onOpenServers) { Text("ALL SERVERS") }
        },
    )
}

/**
 * Home dashboard. Existing connection, traffic, Healthy maintenance and server-picker callbacks
 * are intentionally preserved; this change is visual only.
 */
@Composable
fun HomeScreen(
    isRunning: Boolean,
    healthyState: HealthyState,
    trafficStats: TrafficStatsUiState,
    server: HomeServerInfo?,
    selectedGuid: String?,
    onMainButtonClick: () -> Unit,
    onMaintenanceClick: () -> Unit,
    onSelectServer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val connecting = healthyState.selecting && !isRunning
    val maintenanceRunning = healthyState.stage == HealthyStage.UPDATING_SUBSCRIPTIONS ||
            healthyState.stage == HealthyStage.TESTING_HEALTHY ||
            healthyState.stage == HealthyStage.TESTING_SERVERS
    val shownDelay = healthyState.liveDelayMillis.takeIf { isRunning && it > 0L }
        ?: server?.delayMillis?.takeIf { it > 0L }
    val message = healthyState.notice ?: errorText(healthyState.error)
    val messageIsError = healthyState.notice == null && healthyState.error != null
    var showServerPicker by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        val buttonSize = (maxHeight * 0.31f).coerceIn(154.dp, 194.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            HomeHeader(isRunning, connecting)
            Spacer(Modifier.height(16.dp))
            StatsPanel(trafficStats, Modifier.fillMaxWidth())

            Spacer(Modifier.weight(0.55f))
            Text(
                "VPN CONNECTION",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            ConnectButton(isRunning, connecting, buttonSize, onMainButtonClick)
            ProcessStrip(healthyState, maintenanceRunning, onMaintenanceClick)
            if (message != null) {
                Spacer(Modifier.height(5.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (messageIsError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.tertiary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(0.55f))
            ServerPill(
                name = server?.remarks?.ifBlank { "Server" } ?: "Choose a server",
                delayMillis = shownDelay,
                onClick = { showServerPicker = true },
            )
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
                    Text("The Healthy group has no tested server yet. Press Connect once to build it.")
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
                                        overflow = TextOverflow.Ellipsis,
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
                TextButton(onClick = { showServerPicker = false }) { Text("Close") }
            },
        )
    }
}

private val HealthyTeal = Color(0xFF22C7A2)
private val HealthyTealDeep = Color(0xFF10977D)
private val ConnectingAmber = Color(0xFFE6A23C)
private val ConnectingAmberDeep = Color(0xFFC17A1A)

@Composable
private fun HomeHeader(isRunning: Boolean, connecting: Boolean) {
    val status = when {
        isRunning -> "CONNECTED"
        connecting -> "CONNECTING"
        else -> "READY"
    }
    val statusColor = when {
        isRunning -> HealthyTeal
        connecting -> ConnectingAmber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        Modifier.fillMaxWidth().widthIn(max = 420.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("HEALTHY", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            Text(
                "SECURE CONNECTION",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = statusColor.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.25f)),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor))
                Text(status, style = MaterialTheme.typography.labelSmall, color = statusColor, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ConnectButton(
    isRunning: Boolean,
    connecting: Boolean,
    buttonSize: Dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val topTarget = when {
        isRunning -> HealthyTeal
        connecting -> ConnectingAmber
        else -> colors.surfaceContainerHighest
    }
    val bottomTarget = when {
        isRunning -> HealthyTealDeep
        connecting -> ConnectingAmberDeep
        else -> colors.surfaceContainerHigh
    }
    val top by animateColorAsState(topTarget, tween(450), label = "buttonTop")
    val bottom by animateColorAsState(bottomTarget, tween(450), label = "buttonBottom")
    val content by animateColorAsState(
        if (isRunning || connecting) Color.White else colors.onSurface,
        tween(450),
        label = "buttonContent",
    )
    val glow by animateColorAsState(
        when {
            isRunning -> HealthyTeal
            connecting -> ConnectingAmber
            else -> Color.Transparent
        },
        tween(450),
        label = "buttonGlow",
    )
    val pulse by rememberInfiniteTransition(label = "connectionPulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
        label = "pulsePhase",
    )
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.96f else 1f, label = "pressScale")
    val label = when {
        isRunning -> "CONNECTED"
        connecting -> "CONNECTING"
        else -> "CONNECT"
    }
    val hint = when {
        isRunning -> "Tap to disconnect"
        connecting -> "Tap to cancel"
        else -> "Tap to connect"
    }
    val reach = 25.dp

    Box(Modifier.size(buttonSize + reach * 2), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = buttonSize.toPx() / 2f
            val reachPx = reach.toPx()
            drawCircle(
                color = colors.outlineVariant.copy(alpha = 0.35f),
                radius = radius + 8.dp.toPx(),
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            if (glow.alpha > 0f) {
                val breath = if (isRunning) 0.22f + 0.10f * sin(2.0 * PI * pulse).toFloat() else 0.28f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = breath), Color.Transparent),
                        center = center,
                        radius = radius + reachPx,
                    ),
                    radius = radius + reachPx,
                    center = center,
                )
            }
            if (connecting) {
                for (i in 0..1) {
                    val phase = (pulse + i * 0.5f) % 1f
                    drawCircle(
                        color = ConnectingAmber.copy(alpha = (1f - phase) * 0.5f),
                        radius = radius + phase * reachPx,
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }
        Box(
            Modifier
                .size(buttonSize)
                .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                .shadow(if (isRunning) 18.dp else 8.dp, CircleShape)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(top, bottom)))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("⏻", color = content, style = MaterialTheme.typography.displaySmall)
                Spacer(Modifier.height(2.dp))
                Text(label, color = content, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                Text(hint, color = content.copy(alpha = 0.82f), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ServerPill(name: String, delayMillis: Long?, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = RoundedCornerShape(13.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)) {
                Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                    Text("◈", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "CURRENT SERVER",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (delayMillis != null) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("\${delayMillis} ms", style = MaterialTheme.typography.titleSmall, color = HealthyTealDeep, fontWeight = FontWeight.Bold)
                    Text("PING", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProcessStrip(
    state: HealthyState,
    running: Boolean,
    onMaintenanceClick: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().widthIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = if (state.stage == HealthyStage.FAILED) MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                else HealthyTeal.copy(alpha = 0.13f),
            ) {
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "♥",
                        color = if (state.stage == HealthyStage.FAILED) MaterialTheme.colorScheme.error else HealthyTealDeep,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Text(
                "\${state.poolCount}/" + HealthyConnect.POOL_SIZE,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text("HEALTHY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
            Text(
                statusShort(state),
                style = MaterialTheme.typography.labelSmall,
                color = if (state.stage == HealthyStage.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = onMaintenanceClick,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
            ) {
                Text(if (running) "Stop" else "Test", fontWeight = FontWeight.SemiBold)
            }
        }
        if (running) {
            val progress = if (state.stage == HealthyStage.TESTING_SERVERS && state.totalCount > 0) {
                (state.testedCount.toFloat() / state.totalCount).coerceIn(0f, 1f)
            } else null
            if (progress != null) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun StatsPanel(stats: TrafficStatsUiState, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.widthIn(max = 420.dp),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            Modifier.padding(horizontal = 18.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("NETWORK TRAFFIC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                Text("CURRENT SESSION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TrafficMetric(
                    title = "DOWNLOAD",
                    speed = stats.downloadBytesPerSecond.toSpeedString(),
                    accent = HealthyTealDeep,
                    symbol = "↓",
                    modifier = Modifier.weight(1f),
                )
                VerticalDivider(Modifier.height(48.dp), color = MaterialTheme.colorScheme.outlineVariant)
                TrafficMetric(
                    title = "UPLOAD",
                    speed = stats.uploadBytesPerSecond.toSpeedString(),
                    accent = MaterialTheme.colorScheme.tertiary,
                    symbol = "↑",
                    modifier = Modifier.weight(1f),
                    endAligned = true,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrafficTotal("RECEIVED", formatTrafficBytes(stats.downloadedBytes))
                TrafficTotal("SENT", formatTrafficBytes(stats.uploadedBytes), endAligned = true)
            }
        }
    }
}

@Composable
private fun TrafficMetric(
    title: String,
    speed: String,
    accent: Color,
    symbol: String,
    modifier: Modifier = Modifier,
    endAligned: Boolean = false,
) {
    Column(
        modifier.padding(horizontal = 4.dp),
        horizontalAlignment = if (endAligned) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(symbol, color = accent, fontWeight = FontWeight.Bold)
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
        }
        Text(speed, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun TrafficTotal(label: String, value: String, endAligned: Boolean = false) {
    Column(
        horizontalAlignment = if (endAligned) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

private fun statusShort(state: HealthyState): String = when (state.stage) {
    HealthyStage.UPDATING_SUBSCRIPTIONS -> "Updating subscriptions…"
    HealthyStage.TESTING_HEALTHY -> "Testing Healthy…"
    HealthyStage.TESTING_SERVERS -> "Testing ${state.testedCount}/${state.totalCount}"
    HealthyStage.DONE -> lastUpdateText(state.lastRefreshAt)
    HealthyStage.FAILED -> "No working server"
    HealthyStage.STOPPED -> "Stopped"
    HealthyStage.IDLE ->
        if (state.lastRefreshAt > 0L) lastUpdateText(state.lastRefreshAt) else "Not built yet"
}

private fun lastUpdateText(lastRefreshAt: Long): String {
    if (lastRefreshAt <= 0L) return "Never updated"
    val minutes = ((System.currentTimeMillis() - lastRefreshAt) / 60_000L).coerceAtLeast(0L)
    return when {
        minutes < 1L -> "Updated just now"
        minutes < 60L -> "Updated $minutes min ago"
        else -> "Updated ${minutes / 60L} h ago"
    }
}

private fun errorText(error: String?): String? = when (error) {
    null -> null
    HealthyConnect.ERROR_NO_SERVER -> "No working server found yet"
    HealthyConnect.ERROR_NO_HEALTHY -> "No working server found; Healthy was left unchanged"
    HealthyConnect.ERROR_NEEDS_UI -> "Open the app and allow the VPN permission"
    else -> error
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
