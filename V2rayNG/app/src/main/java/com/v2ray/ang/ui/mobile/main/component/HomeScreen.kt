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
 * Home: the Connect button (its colour, glow and label carry the connection state), the current
 * server as a tappable pill, the status line of the Healthy process with its start/stop control,
 * and a framed panel with the speeds and totals at the bottom.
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

    // Live delay of the connected server wins over the stored test result.
    val shownDelay = healthyState.liveDelayMillis.takeIf { isRunning && it > 0L }
        ?: server?.delayMillis?.takeIf { it > 0L }

    val message = healthyState.notice ?: errorText(healthyState.error)
    val messageIsError = healthyState.notice == null && healthyState.error != null

    var showServerPicker by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        // The button shrinks on short screens so nothing ever needs scrolling.
        val buttonSize = (maxHeight * 0.30f).coerceIn(116.dp, 176.dp)

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                ConnectButton(
                    isRunning = isRunning,
                    connecting = connecting,
                    buttonSize = buttonSize,
                    onClick = onMainButtonClick,
                )
                Spacer(Modifier.height(2.dp))
                ServerPill(
                    name = server?.remarks?.ifBlank { "Server" } ?: "Choose a server",
                    delayMillis = shownDelay,
                    onClick = { showServerPicker = true },
                )
                Spacer(Modifier.height(10.dp))
                ProcessStrip(
                    state = healthyState,
                    running = maintenanceRunning,
                    onMaintenanceClick = onMaintenanceClick,
                )
                if (message != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            StatsPanel(
                stats = trafficStats,
                modifier = Modifier.fillMaxWidth(),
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

private val ConnectedBlue = Color(0xFF2F7BF5)
private val ConnectedBlueDark = Color(0xFF1B54C4)
private val ConnectingAmber = Color(0xFFE5A400)
private val ConnectingAmberDark = Color(0xFFC08400)

/**
 * The Connect button. The state is shown by colour (grey, amber, blue), a soft halo, rings that
 * pulse while connecting, a slow breathing glow while connected, and a small press effect.
 */
@Composable
private fun ConnectButton(
    isRunning: Boolean,
    connecting: Boolean,
    buttonSize: Dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val topTarget = when {
        isRunning -> ConnectedBlue
        connecting -> ConnectingAmber
        else -> colors.surfaceContainerHighest
    }
    val bottomTarget = when {
        isRunning -> ConnectedBlueDark
        connecting -> ConnectingAmberDark
        else -> colors.surfaceContainerHigh
    }
    val top by animateColorAsState(topTarget, tween(500), label = "buttonTop")
    val bottom by animateColorAsState(bottomTarget, tween(500), label = "buttonBottom")
    val content by animateColorAsState(
        if (isRunning || connecting) Color.White else colors.onSurface,
        tween(500),
        label = "buttonContent"
    )
    val glow by animateColorAsState(
        when {
            isRunning -> ConnectedBlue
            connecting -> ConnectingAmber
            else -> Color.Transparent
        },
        tween(500),
        label = "buttonGlow"
    )

    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
        label = "pulsePhase"
    )

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "pressScale")

    val label = when {
        isRunning -> "CONNECTED"
        connecting -> "CONNECTING"
        else -> "CONNECT"
    }
    val hint = when {
        isRunning -> "Tap to disconnect"
        connecting -> "Tap to cancel"
        else -> null
    }
    val reach = 28.dp

    Box(
        modifier = Modifier.size(buttonSize + reach * 2),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val radius = buttonSize.toPx() / 2f
            val reachPx = reach.toPx()

            if (glow.alpha > 0f) {
                val breath = if (isRunning) 0.30f + 0.10f * sin(2.0 * PI * pulse).toFloat() else 0.35f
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
                        color = ConnectingAmber.copy(alpha = (1f - phase) * 0.55f),
                        radius = radius + phase * reachPx,
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size(buttonSize)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .shadow(if (isRunning) 14.dp else 4.dp, CircleShape)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(top, bottom)))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = label,
                    color = content,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (hint != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = hint,
                        color = content.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

/** Server summary card; tapping it keeps the existing server-picker behavior. */
@Composable
private fun ServerPill(name: String, delayMillis: Long?, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 360.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(42.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("⌁", color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.headlineSmall)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (delayMillis != null) {
                    Text(
                        "${delayMillis} ms",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text("PING", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Select", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            Text("›", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Healthy pool status card. The same progress and maintenance callbacks are retained.
 */
@Composable
private fun ProcessStrip(
    state: HealthyState,
    running: Boolean,
    onMaintenanceClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().widthIn(max = 360.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = when {
                        state.stage == HealthyStage.FAILED -> MaterialTheme.colorScheme.errorContainer
                        running -> MaterialTheme.colorScheme.tertiaryContainer
                        else -> MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "♥",
                            color = when {
                                state.stage == HealthyStage.FAILED -> MaterialTheme.colorScheme.onErrorContainer
                                running -> MaterialTheme.colorScheme.onTertiaryContainer
                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text("HEALTHY POOL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    Text(
                        "${state.poolCount} / ${HealthyConnect.POOL_SIZE} servers",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                TextButton(
                    onClick = onMaintenanceClick,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(if (running) "Stop" else "Update & test", fontWeight = FontWeight.SemiBold)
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
            } else {
                Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    val fraction = (state.poolCount.toFloat() / HealthyConnect.POOL_SIZE).coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth(fraction).height(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    statusShort(state),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.stage == HealthyStage.FAILED) {
                    Text("Needs attention", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/** Compact 2×2 traffic dashboard with stronger hierarchy for live speeds. */
@Composable
private fun StatsPanel(stats: TrafficStatsUiState, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCell("↓  DOWNLOAD", stats.downloadBytesPerSecond.toSpeedString(), MaterialTheme.colorScheme.primary, Modifier.weight(1f), true)
                StatCell("↑  UPLOAD", stats.uploadBytesPerSecond.toSpeedString(), MaterialTheme.colorScheme.tertiary, Modifier.weight(1f), true)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCell("↓  RECEIVED", formatTrafficBytes(stats.downloadedBytes), MaterialTheme.colorScheme.primary, Modifier.weight(1f), false)
                StatCell("↑  SENT", formatTrafficBytes(stats.uploadedBytes), MaterialTheme.colorScheme.tertiary, Modifier.weight(1f), false)
            }
        }
    }
}

@Composable
private fun StatCell(
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
    emphasize: Boolean,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = if (emphasize) 13.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            text = value,
            style = if (emphasize) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
