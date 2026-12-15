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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.mobile.main.MainAction
import com.v2ray.ang.ui.mobile.main.MainStatus
import com.v2ray.ang.vm.MainViewModel
import java.util.Locale

private const val HEALTHY_GROUP_ID = "healthy_pool_group"
private const val VERIFIED_GROUP_ID = "verified_pool_group"

data class HomeServerInfo(
    val guid: String,
    val remarks: String,
    val address: String,
    val delayMillis: Long,
    val downloadSpeedMbps: Double,
    val downloadStability: Double,
    val ttfbMillis: Long,
    val testedAt: Long,
)

data class HomePickItem(
    val guid: String,
    val remarks: String,
    val delayMillis: Long,
    val downloadSpeedMbps: Double = 0.0,
    val downloadStability: Double = 0.0,
    val downloadTestedAt: Long = 0L,
)

fun loadHomeServerInfo(guid: String?): HomeServerInfo? {
    if (guid.isNullOrBlank()) return null
    val profile = MmkvManager.decodeServerConfig(guid) ?: return null
    val info = MmkvManager.decodeServerAffiliationInfo(guid)
    val host = profile.server.orEmpty()
    val port = profile.serverPort.orEmpty()
    val address = when {
        host.isBlank() -> ""
        port.isBlank() -> host
        else -> "$host:$port"
    }
    return HomeServerInfo(
        guid = guid,
        remarks = profile.remarks,
        address = address,
        delayMillis = info?.testDelayMillis ?: 0L,
        downloadSpeedMbps = info?.downloadSpeedMbps ?: 0.0,
        downloadStability = info?.downloadStability ?: 0.0,
        ttfbMillis = info?.downloadTtfbMillis ?: 0L,
        testedAt = info?.downloadTestedAt ?: 0L,
    )
}

fun loadHealthyTop(limit: Int): List<HomePickItem> =
    MmkvManager.decodeServerList(HEALTHY_GROUP_ID)
        .distinct()
        .mapNotNull { guid ->
            val info = MmkvManager.decodeServerAffiliationInfo(guid) ?: return@mapNotNull null
            if (info.testDelayMillis <= 0L) return@mapNotNull null
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            HomePickItem(guid, profile.remarks, info.testDelayMillis)
        }
        .sortedBy { it.delayMillis }
        .take(limit)

fun loadVerifiedTop(limit: Int): List<HomePickItem> =
    MmkvManager.decodeServerList(VERIFIED_GROUP_ID)
        .distinct()
        .mapNotNull { guid ->
            val info = MmkvManager.decodeServerAffiliationInfo(guid) ?: return@mapNotNull null
            if (info.testDelayMillis <= 0L || info.downloadTestedAt <= 0L ||
                info.downloadSpeedMbps < 5.0 || info.downloadStability < 0.70
            ) return@mapNotNull null
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            HomePickItem(
                guid = guid,
                remarks = profile.remarks,
                delayMillis = info.testDelayMillis,
                downloadSpeedMbps = info.downloadSpeedMbps,
                downloadStability = info.downloadStability,
                downloadTestedAt = info.downloadTestedAt,
            )
        }
        .take(limit)

fun loadServerPickerTop(limit: Int): List<HomePickItem> = loadVerifiedTop(limit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTopBar(
    onOpenServers: () -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Healthy",
                    fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "Manager",
                    fontWeight = FontWeight.Normal,
                    style = MaterialTheme.typography.titleLarge,
                    color = homePalette().accent
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    painterResource(R.drawable.ic_menu_24dp),
                    contentDescription = stringResource(R.string.acc_open_menu),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text("Subscriptions") },
                    onClick = { menuExpanded = false; onNavigate(MainDestination.Subscriptions) }
                )
                DropdownMenuItem(
                    text = { Text("Settings") },
                    onClick = { menuExpanded = false; onNavigate(MainDestination.Settings) }
                )
                DropdownMenuItem(
                    text = { Text("About") },
                    onClick = { menuExpanded = false; onNavigate(MainDestination.About) }
                )
            }
        },
        actions = {
            TextButton(onClick = onOpenServers) {
                Text("Servers", fontWeight = FontWeight.SemiBold, color = homePalette().accent)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    )
}

/** Accent colours of the home screen, picked for the current light or dark theme. */
private data class HomePalette(
    val accent: Color,
    val accentDeep: Color,
    val amber: Color,
    val amberDeep: Color,
    val onFilled: Color,
) {
    val accentSoft: Color get() = accent.copy(alpha = 0.14f)
}

@Composable
private fun homePalette(): HomePalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (dark) {
        HomePalette(
            accent = Color(0xFF2DD4B0),
            accentDeep = Color(0xFF17A98A),
            amber = Color(0xFFF2B84B),
            amberDeep = Color(0xFFC98A1C),
            onFilled = Color(0xFF05241E),
        )
    } else {
        HomePalette(
            accent = Color(0xFF0B7F68),
            accentDeep = Color(0xFF075E4D),
            amber = Color(0xFFB36B00),
            amberDeep = Color(0xFF8A5200),
            onFilled = Color.White,
        )
    }
}

/**
 * Home dashboard: one round connect button, then server, traffic and Healthy-pool cards on a
 * single screen. Connection, traffic, maintenance and server-picker callbacks are unchanged;
 * this is a visual change only.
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
    val palette = homePalette()
    val downloadTestState by HealthyConnect.verifiedDownloadState.collectAsStateWithLifecycle()
    val verifiedRefreshTick by HealthyConnect.refreshTick.collectAsStateWithLifecycle()
    val connecting = healthyState.selecting && !isRunning
    val maintenanceRunning = healthyState.stage == HealthyStage.UPDATING_SUBSCRIPTIONS ||
            healthyState.stage == HealthyStage.TESTING_HEALTHY ||
            healthyState.stage == HealthyStage.TESTING_SERVERS
    val shownDelay = healthyState.liveDelayMillis.takeIf { isRunning && it > 0L }
        ?: server?.delayMillis?.takeIf { it > 0L }
    val message = healthyState.notice ?: errorText(healthyState.error)
    val messageIsError = healthyState.notice == null && healthyState.error != null
    var showServerPicker by remember { mutableStateOf(false) }
    var showDownloadTestConfirm by remember { mutableStateOf(false) }

    val title = when {
        isRunning -> "Connected"
        connecting -> "Connecting…"
        else -> "Disconnected"
    }
    val subtitle = when {
        isRunning -> "Tap the button to disconnect"
        connecting -> "Finding the fastest server"
        else -> "Tap to connect to the fastest server"
    }
    val titleColor = when {
        isRunning -> palette.accent
        connecting -> palette.amber
        else -> MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val ringSize = (maxHeight - 96.dp).coerceIn(150.dp, 232.dp)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ConnectButton(
                    isRunning = isRunning,
                    connecting = connecting,
                    ringSize = ringSize,
                    palette = palette,
                    onClick = onMainButtonClick
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = titleColor
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        ServerCard(
            name = server?.remarks?.ifBlank { "Server" } ?: "Choose a server",
            delayMillis = shownDelay,
            palette = palette,
            onClick = { showServerPicker = true }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (isRunning) 1f else 0.5f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TrafficTile(
                label = "↓ DOWNLOAD",
                speed = trafficStats.downloadBytesPerSecond.toSpeedString(),
                total = formatTrafficBytes(trafficStats.downloadedBytes),
                accent = palette.accent,
                modifier = Modifier.weight(1f)
            )
            TrafficTile(
                label = "↑ UPLOAD",
                speed = trafficStats.uploadBytesPerSecond.toSpeedString(),
                total = formatTrafficBytes(trafficStats.uploadedBytes),
                accent = palette.amber,
                modifier = Modifier.weight(1f)
            )
        }

        HealthyCard(
            state = healthyState,
            running = maintenanceRunning,
            palette = palette,
            onMaintenanceClick = onMaintenanceClick
        )

        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelMedium,
                color = if (messageIsError) MaterialTheme.colorScheme.error
                else palette.accent,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showServerPicker) {
        // Read when the dialog opens and whenever the test progress changes.
        val topServers = remember(
            showServerPicker,
            healthyState.stage,
            healthyState.testedCount,
            healthyState.poolCount,
            verifiedRefreshTick,
            selectedGuid,
        ) {
            loadServerPickerTop(5)
        }
        val hasVerifiedCandidates = loadVerifiedTop(1).isNotEmpty()
        AlertDialog(
            onDismissRequest = { if (!downloadTestState.running) showServerPicker = false },
            title = {
                Text(
                    "Choose a server",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                if (topServers.isEmpty()) {
                    Text(
                        "The Healthy group has no tested server yet. Press Connect once to build it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        topServers.forEachIndexed { index, item ->
                            ServerPickItem(
                                item = item,
                                index = index,
                                isSelected = item.guid == selectedGuid,
                                palette = palette,
                                onClick = {
                                    if (!downloadTestState.running) {
                                        showServerPicker = false
                                        onSelectServer(item.guid)
                                    }
                                }
                            )
                        }
                        if (hasVerifiedCandidates) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(
                                enabled = !downloadTestState.running && !HealthyConnect.isBusy(),
                                onClick = { showDownloadTestConfirm = true }
                            ) {
                                Text("Manual deep speed test (up to 8 MiB)")
                            }
                        }
                        if (downloadTestState.running) {
                            LinearProgressIndicator(
                                progress = {
                                    if (downloadTestState.totalCount > 0) {
                                        downloadTestState.testedCount.toFloat() / downloadTestState.totalCount.toFloat()
                                    } else 0f
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Testing ${downloadTestState.testedCount}/${downloadTestState.totalCount}: ${downloadTestState.currentServer}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { HealthyConnect.cancelVerifiedDownloadTest() }) {
                                Text("Cancel test")
                            }
                        } else if (downloadTestState.message != null) {
                            Text(
                                downloadTestState.message.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !downloadTestState.running,
                    onClick = { showServerPicker = false }
                ) {
                    Text("Close", fontWeight = FontWeight.SemiBold)
                }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
        if (showDownloadTestConfirm) {
            AlertDialog(
                onDismissRequest = { showDownloadTestConfirm = false },
                title = { Text("Run manual deep speed test?") },
                text = {
                    Text(
                        "The test checks up to 8 Verified servers in sequence. " +
                            "Each server receives two downloads capped at 512 KiB each. " +
                            "Maximum payload is about 8 MiB, plus network overhead. " +
                            "No automatic or periodic downloads will run."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showDownloadTestConfirm = false
                        HealthyConnect.startVerifiedDownloadTest()
                    }) { Text("Start test") }
                },
                dismissButton = {
                    TextButton(onClick = { showDownloadTestConfirm = false }) { Text("Not now") }
                },
                shape = RoundedCornerShape(24.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    mainViewModel: MainViewModel,
    onAction: (MainAction) -> Unit,
    onOpenServers: () -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val loading by mainViewModel.isLoading.collectAsStateWithLifecycle()
    val palette = homePalette()
    val selectedGuid = uiState.selectedGuid
    val server = remember(selectedGuid, uiState.groups, uiState.status, loading) {
        loadHomeServerInfo(selectedGuid)
    }
    val verified = remember(uiState.groups, uiState.status, loading) { loadVerifiedTop(10) }
    val healthy = remember(uiState.groups, uiState.status, loading) { loadHealthyTop(50) }
    val connecting = loading && !uiState.isRunning
    val busy = loading || uiState.isTesting
    val maintenanceRunning = busy
    val shownDelay = server?.delayMillis?.takeIf { it > 0L }
    val statusMessage = when {
        uiState.status is MainStatus.TestProgress -> uiState.status.progress
        uiState.status is MainStatus.ConnectionTest -> mainViewModel.formatStatus(uiState.status)
        uiState.status is MainStatus.Testing -> "Testing server connection…"
        uiState.isRunning -> "VPN connection is active"
        connecting -> "Preparing connection…"
        else -> "Ready to connect to the selected server"
    }
    var showServerPicker by remember { mutableStateOf(false) }
    var showManualTestConfirm by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { HomeTopBar(onOpenServers = onOpenServers, onNavigate = onNavigate) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            BoxWithConstraints(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val ringSize = (maxHeight - 96.dp).coerceIn(150.dp, 232.dp)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ConnectButton(
                        isRunning = uiState.isRunning,
                        connecting = connecting,
                        ringSize = ringSize,
                        palette = palette,
                        onClick = { if (!busy) onAction(MainAction.ToggleService) }
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            when {
                                uiState.isRunning -> "Connected"
                                connecting -> "Connecting…"
                                else -> "Disconnected"
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                uiState.isRunning -> palette.accent
                                connecting -> palette.amber
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                uiState.isRunning -> "Tap the button to disconnect"
                                connecting -> "Preparing your VPN connection"
                                else -> "Tap to connect to the selected server"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            ServerCard(
                name = server?.remarks?.ifBlank { "Server" } ?: "Choose a server",
                delayMillis = shownDelay,
                palette = palette,
                onClick = { showServerPicker = true }
            )
            if (!server?.address.isNullOrBlank()) {
                Text(
                    server?.address.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().alpha(if (uiState.isRunning) 1f else 0.65f),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TrafficTile(
                    label = "DEEP DOWNLOAD",
                    speed = server?.takeIf { it.testedAt > 0L }?.let {
                        String.format(Locale.ROOT, "%.1f Mbps", it.downloadSpeedMbps)
                    } ?: "Not tested",
                    total = server?.takeIf { it.ttfbMillis > 0L }?.let { "${it.ttfbMillis} ms" } ?: "—",
                    accent = palette.accent,
                    modifier = Modifier.weight(1f),
                    detailLabel = "Average TTFB"
                )
                TrafficTile(
                    label = "STABILITY",
                    speed = server?.takeIf { it.testedAt > 0L }?.let {
                        String.format(Locale.ROOT, "%.0f%%", it.downloadStability * 100.0)
                    } ?: "—",
                    total = shownDelay?.let { "${it} ms" } ?: "—",
                    accent = palette.amber,
                    modifier = Modifier.weight(1f),
                    detailLabel = "Latency"
                )
            }

            HealthyCard(
                healthyCount = healthy.size,
                verifiedCount = verified.size,
                running = maintenanceRunning,
                palette = palette,
                onBuild = { onAction(MainAction.BuildVerifiedPool) },
                onManualTest = { showManualTestConfirm = true },
                manualEnabled = !busy && verified.isNotEmpty()
            )

            Text(
                statusMessage,
                style = MaterialTheme.typography.labelMedium,
                color = if (uiState.status is MainStatus.ConnectionTest &&
                    (uiState.status as MainStatus.ConnectionTest).result.delayMillis < 0
                ) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showServerPicker) {
        val topServers = remember(showServerPicker, uiState.groups, uiState.status, loading, selectedGuid) {
            loadServerPickerTop(5)
        }
        AlertDialog(
            onDismissRequest = { if (!busy) showServerPicker = false },
            title = {
                Text(
                    "Choose a Verified server",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                if (topServers.isEmpty()) {
                    Text(
                        "No qualified Verified servers are available yet. Build the Verified pool first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        topServers.forEachIndexed { index, item ->
                            ServerPickItem(
                                item = item,
                                index = index,
                                isSelected = item.guid == selectedGuid,
                                palette = palette,
                                onClick = {
                                    if (!busy) {
                                        showServerPicker = false
                                        onAction(MainAction.SelectServer(item.guid))
                                    }
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { showServerPicker = false }) {
                    Text("Close", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                if (topServers.isEmpty()) {
                    TextButton(enabled = !busy, onClick = {
                        showServerPicker = false
                        onAction(MainAction.BuildVerifiedPool)
                    }) { Text("Build pool") }
                } else {
                    TextButton(enabled = !busy, onClick = {
                        showServerPicker = false
                        showManualTestConfirm = true
                    }) { Text("Manual deep test") }
                }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }

    if (showManualTestConfirm) {
        AlertDialog(
            onDismissRequest = { showManualTestConfirm = false },
            title = { Text("Run manual deep test?") },
            text = {
                Text(
                    "The test checks up to 10 current Verified servers and stops after 5 pass. " +
                        "Each attempt uses two downloads capped at 512 KiB each. " +
                        "Maximum payload is about 10 MiB, plus network overhead."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showManualTestConfirm = false
                    onAction(MainAction.ManualVerifiedTest)
                }) { Text("Start test") }
            },
            dismissButton = {
                TextButton(onClick = { showManualTestConfirm = false }) { Text("Not now") }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    }
}

@Composable
private fun HealthyCard(
    healthyCount: Int,
    verifiedCount: Int,
    running: Boolean,
    palette: HomePalette,
    onBuild: () -> Unit,
    onManualTest: () -> Unit,
    manualEnabled: Boolean,
) {
    val progress = (verifiedCount.toFloat() / 10f).coerceIn(0f, 1f)
    HomeCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "$healthyCount Healthy · $verifiedCount / 10 Verified",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Picker: ${verifiedCount.coerceAtMost(5)}/5 · Backups: ${(verifiedCount - 5).coerceIn(0, 5)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    onClick = onBuild,
                    enabled = !running,
                    shape = RoundedCornerShape(22.dp),
                    color = palette.accentSoft
                ) {
                    Box(
                        Modifier.defaultMinSize(minWidth = 88.dp, minHeight = 44.dp)
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (running) "Working…" else "Build",
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = palette.accent,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
            TextButton(
                enabled = manualEnabled,
                onClick = onManualTest,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Manual deep test · up to 10 servers")
            }
        }
    }
}
@Composable
private fun ConnectButton(
    isRunning: Boolean,
    connecting: Boolean,
    ringSize: Dp,
    palette: HomePalette,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val topTarget = when {
        isRunning -> palette.accent
        connecting -> palette.amber
        else -> colors.surfaceContainerHighest
    }
    val bottomTarget = when {
        isRunning -> palette.accentDeep
        connecting -> palette.amberDeep
        else -> colors.surfaceContainerHigh
    }
    val top by animateColorAsState(topTarget, tween(400), label = "buttonTop")
    val bottom by animateColorAsState(bottomTarget, tween(400), label = "buttonBottom")
    val iconColor by animateColorAsState(
        if (isRunning || connecting) palette.onFilled else colors.onSurface,
        tween(400),
        label = "buttonIcon"
    )

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "pressScale")

    val label = when {
        isRunning -> "Disconnect"
        connecting -> "Connecting"
        else -> "Connect"
    }

    Box(Modifier.size(ringSize), contentAlignment = Alignment.Center) {
        if (connecting) {
            SpinnerRing(color = palette.amber, modifier = Modifier.matchParentSize())
        } else {
            StaticRing(
                solid = isRunning,
                solidColor = palette.accent.copy(alpha = 0.35f),
                dashColor = colors.outlineVariant,
                modifier = Modifier.matchParentSize()
            )
        }

        Box(
            Modifier
                .size(ringSize * 0.76f)
                .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                .shadow(
                    if (isRunning) 18.dp else 0.dp,
                    CircleShape,
                    ambientColor = top,
                    spotColor = top
                )
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(top, bottom)))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            PowerIcon(color = iconColor, size = ringSize * 0.27f)
        }
    }
}

@Composable
private fun StaticRing(
    solid: Boolean,
    solidColor: Color,
    dashColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 2.dp.toPx()
        val radius = (size.minDimension - stroke) / 2f
        if (solid) {
            drawCircle(solidColor, radius = radius, style = Stroke(width = stroke))
        } else {
            drawCircle(
                dashColor,
                radius = radius,
                style = Stroke(
                    width = stroke,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 12f))
                )
            )
        }
    }
}

@Composable
private fun SpinnerRing(color: Color, modifier: Modifier = Modifier) {
    val rotation by rememberInfiniteTransition(label = "spin").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing)),
        label = "spinAngle"
    )
    Canvas(modifier) {
        val stroke = 3.dp.toPx()
        val radius = (size.minDimension - stroke) / 2f
        drawCircle(color.copy(alpha = 0.18f), radius = radius, style = Stroke(width = stroke))
        drawArc(
            color = color,
            startAngle = rotation,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
    }
}

/** Power symbol drawn as a vector so it looks the same on every phone. */
@Composable
private fun PowerIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width / 24f
        val w = 2f * s
        drawLine(
            color = color,
            start = Offset(12f * s, 3f * s),
            end = Offset(12f * s, 12f * s),
            strokeWidth = w,
            cap = StrokeCap.Round
        )
        drawArc(
            color = color,
            startAngle = -50f,
            sweepAngle = 280f,
            useCenter = false,
            topLeft = Offset(4f * s, 4f * s),
            size = Size(16f * s, 16f * s),
            style = Stroke(width = w, cap = StrokeCap.Round)
        )
    }
}

/** Simple globe symbol for the server card. */
@Composable
private fun GlobeIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width / 24f
        val style = Stroke(width = 2f * s, cap = StrokeCap.Round)
        drawCircle(color, radius = 9f * s, center = Offset(12f * s, 12f * s), style = style)
        drawLine(
            color = color,
            start = Offset(3f * s, 12f * s),
            end = Offset(21f * s, 12f * s),
            strokeWidth = 2f * s,
            cap = StrokeCap.Round
        )
        drawOval(
            color = color,
            topLeft = Offset(7.5f * s, 3f * s),
            size = Size(9f * s, 18f * s),
            style = style
        )
    }
}

@Composable
private fun HomeCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        content = content
    )
}

@Composable
private fun ServerCard(
    name: String,
    delayMillis: Long?,
    palette: HomePalette,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.accentSoft),
                contentAlignment = Alignment.Center
            ) {
                GlobeIcon(color = palette.accent, size = 20.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "CURRENT SERVER",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (delayMillis != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(palette.accentSoft)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        "$delayMillis ms",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TrafficTile(
    label: String,
    speed: String,
    total: String,
    accent: Color,
    modifier: Modifier = Modifier,
    detailLabel: String = "Total",
) {
    HomeCard(modifier = modifier) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Text(
                speed,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false
            )
            Text(
                "$detailLabel $total",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ServerPickItem(
    item: HomePickItem,
    index: Int,
    isSelected: Boolean,
    palette: HomePalette,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (isSelected) palette.accent.copy(alpha = 0.5f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(palette.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "${index + 1}",
                        color = palette.accent,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Text(
                    text = item.remarks.ifBlank { "Server" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.size(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.accentSoft)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (item.downloadSpeedMbps > 0.0 && item.downloadTestedAt > 0L) {
                        String.format(
                            java.util.Locale.ROOT,
                            "%.1f Mbps · %d ms",
                            item.downloadSpeedMbps,
                            item.delayMillis
                        )
                    } else {
                        "${item.delayMillis} ms"
                    },
                    color = palette.accent,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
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
