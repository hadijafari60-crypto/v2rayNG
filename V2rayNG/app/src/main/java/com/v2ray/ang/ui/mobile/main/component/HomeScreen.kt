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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import com.v2ray.ang.dto.TrafficStatsUiState
import com.v2ray.ang.extension.toSpeedString
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.healthy.AutomaticDeepTestState
import com.v2ray.ang.healthy.HealthyConnect
import com.v2ray.ang.healthy.HealthyStage
import com.v2ray.ang.healthy.HealthyState
import com.v2ray.ang.healthy.VerifiedDownloadQualification
import com.v2ray.ang.healthy.VerifiedDownloadState
import com.v2ray.ang.healthy.VerifiedRankedServer
import com.v2ray.ang.healthy.VerifiedRanking

/** What the home screen shows about the selected server. */
data class HomeServerInfo(
    val remarks: String,
    val address: String,
    val delayMillis: Long,
)

/** A server offered by the "change server" dialog. */
data class HomePickItem(
    val guid: String,
    val remarks: String,
    val delayMillis: Long,
    val downloadSpeedMbps: Double = 0.0,
    val downloadStability: Double = 0.0,
    val downloadTestedAt: Long = 0L,
    val downloadTtfbMillis: Long = Long.MAX_VALUE,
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

/** Returns only deep-qualified Verified candidates in the approved deterministic order. */
fun loadVerifiedTop(limit: Int): List<HomePickItem> {
    if (limit <= 0) return emptyList()
    val candidates = MmkvManager.decodeServerList(HealthyConnect.VERIFIED_GROUP_ID)
        .mapNotNull { guid ->
            val info = MmkvManager.decodeServerAffiliationInfo(guid) ?: return@mapNotNull null
            val delay = info.testDelayMillis
            if (delay <= 0L || info.downloadTestedAt <= 0L ||
                !VerifiedDownloadQualification.isQualified(
                    info.downloadSpeedMbps,
                    info.downloadStability,
                )
            ) return@mapNotNull null
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            if (profile.description?.startsWith(HealthyConnect.VERIFIED_PENDING_PREFIX) == true) {
                return@mapNotNull null
            }
            HomePickItem(
                guid = guid,
                remarks = profile.remarks,
                delayMillis = delay,
                downloadSpeedMbps = info.downloadSpeedMbps,
                downloadStability = info.downloadStability,
                downloadTtfbMillis = info.downloadTtfbMillis,
                downloadTestedAt = info.downloadTestedAt,
            )
        }
    val byGuid = candidates.associateBy { it.guid }
    val ranked = candidates.map {
        VerifiedRankedServer(
            guid = it.guid,
            averageSpeedMbps = it.downloadSpeedMbps,
            stability = it.downloadStability,
            ttfbMillis = it.downloadTtfbMillis,
            delayMillis = it.delayMillis,
            testedAt = it.downloadTestedAt,
        )
    }
    return VerifiedRanking.sort(ranked).mapNotNull { byGuid[it.guid] }.take(limit)
}

/** The picker must never offer a Healthy server that has not passed deep qualification. */
fun loadServerPickerTop(limit: Int): List<HomePickItem> = loadVerifiedTop(limit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTopBar(
    onMenuClick: () -> Unit,
    onOpenServers: () -> Unit,
) {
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
            IconButton(onClick = onMenuClick) {
                Icon(
                    painterResource(R.drawable.ic_menu_24dp),
                    contentDescription = stringResource(R.string.acc_open_menu),
                    tint = MaterialTheme.colorScheme.onSurface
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
    val automaticDeepTestState by HealthyConnect.automaticDeepTestState.collectAsStateWithLifecycle()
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
    var showHealthyDeepTestConfirm by remember { mutableStateOf(false) }
    var showComparisonConfirm by remember { mutableStateOf(false) }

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

        if (automaticDeepTestState.running || downloadTestState.running) {
            DeepTestStatusBanner(
                automaticState = automaticDeepTestState,
                manualState = downloadTestState,
            )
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
            onMaintenanceClick = onMaintenanceClick,
            deepTestState = automaticDeepTestState,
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
        val comparisonCandidate = topServers.firstOrNull { it.guid == selectedGuid }
            ?: topServers.firstOrNull()
        AlertDialog(
            onDismissRequest = { showServerPicker = false },
            title = {
                Text(
                    stringResource(R.string.healthy_server_picker_title),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (topServers.isEmpty()) {
                        Text(
                            stringResource(R.string.healthy_verified_empty_picker),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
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
                    }

                    if (hasVerifiedCandidates) {
                        TextButton(
                            enabled = !downloadTestState.running && !HealthyConnect.isBusy(),
                            onClick = { showDownloadTestConfirm = true }
                        ) {
                            Text(stringResource(R.string.healthy_verified_manual_test_button))
                        }
                        TextButton(
                            enabled = !downloadTestState.running && !HealthyConnect.isBusy(),
                            onClick = { showComparisonConfirm = true }
                        ) {
                            Text("Compare deep-test methods")
                        }
                    } else {
                        TextButton(
                            enabled = !downloadTestState.running && !HealthyConnect.isBusy(),
                            onClick = { showHealthyDeepTestConfirm = true }
                        ) {
                            Text(stringResource(R.string.healthy_verified_discovery_button))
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
                            stringResource(
                                R.string.healthy_verified_manual_progress,
                                downloadTestState.testedCount,
                                downloadTestState.totalCount,
                                downloadTestState.currentServer,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { HealthyConnect.cancelVerifiedDownloadTest() }) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    } else if (downloadTestState.message != null) {
                        Text(
                            downloadTestState.message.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    val singleMbps = downloadTestState.comparisonSingleMbps
                    val parallelMbps = downloadTestState.comparisonParallelMbps
                    if (hasVerifiedCandidates && singleMbps != null && parallelMbps != null) {
                        val difference = kotlin.math.abs(singleMbps - parallelMbps)
                        val winner = when {
                            singleMbps > parallelMbps -> stringResource(R.string.healthy_compare_single_wins)
                            parallelMbps > singleMbps -> stringResource(R.string.healthy_compare_parallel_wins)
                            else -> stringResource(R.string.healthy_compare_tie)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.healthy_compare_title), fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.healthy_compare_single, singleMbps,
                                downloadTestState.comparisonSingleDurationMillis ?: 0L), style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.healthy_compare_parallel, parallelMbps,
                                downloadTestState.comparisonParallelDurationMillis ?: 0L), style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.healthy_compare_winner, winner), fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodySmall)
                            Text(stringResource(R.string.healthy_compare_difference, difference),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = true,
                    onClick = { showServerPicker = false }
                ) {
                    Text(stringResource(R.string.action_close), fontWeight = FontWeight.SemiBold)
                }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
        if (showDownloadTestConfirm) {
            AlertDialog(
                onDismissRequest = { showDownloadTestConfirm = false },
                title = { Text(stringResource(R.string.healthy_verified_manual_confirm_title)) },
                text = {
                    Text(
                        stringResource(R.string.healthy_verified_manual_test_details)
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showDownloadTestConfirm = false
                        HealthyConnect.startVerifiedDownloadTest()
                    }) { Text(stringResource(R.string.healthy_verified_manual_start)) }
                },
                dismissButton = {
                    TextButton(onClick = { showDownloadTestConfirm = false }) { Text(stringResource(R.string.healthy_verified_manual_not_now)) }
                },
                shape = RoundedCornerShape(24.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        }
        if (showHealthyDeepTestConfirm) {
            AlertDialog(
                onDismissRequest = { showHealthyDeepTestConfirm = false },
                title = { Text(stringResource(R.string.healthy_verified_discovery_confirm_title)) },
                text = { Text(stringResource(R.string.healthy_verified_discovery_details)) },
                confirmButton = {
                    TextButton(onClick = {
                        showHealthyDeepTestConfirm = false
                        HealthyConnect.startHealthyDeepTest()
                    }) {
                        Text(stringResource(R.string.healthy_verified_discovery_start))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showHealthyDeepTestConfirm = false }) {
                        Text(stringResource(R.string.healthy_verified_manual_not_now))
                    }
                },
                shape = RoundedCornerShape(24.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        }
        if (showComparisonConfirm) {
            AlertDialog(
                onDismissRequest = { showComparisonConfirm = false },
                title = { Text("Compare deep-test methods") },
                text = {
                    Text(
                        "Runs one 512 KiB single-connection download and four concurrent 128 KiB " +
                            "downloads through ${comparisonCandidate?.remarks ?: "the selected Verified server"}. " +
                            "Total payload is at most 1 MiB. This diagnostic does not change Verified membership or metrics."
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = comparisonCandidate != null &&
                            !downloadTestState.running && !HealthyConnect.isBusy(),
                        onClick = {
                            val guid = comparisonCandidate?.guid
                            showComparisonConfirm = false
                            if (guid != null) HealthyConnect.startVerifiedDownloadComparisonTest(guid)
                        }
                    ) { Text("Run comparison") }
                },
                dismissButton = {
                    TextButton(onClick = { showComparisonConfirm = false }) {
                        Text(stringResource(R.string.healthy_verified_manual_not_now))
                    }
                },
                shape = RoundedCornerShape(24.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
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
                "Total $total",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DeepTestStatusBanner(
    automaticState: AutomaticDeepTestState,
    manualState: VerifiedDownloadState,
) {
    HomeCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (automaticState.running) {
                Text(
                    stringResource(R.string.healthy_auto_deep_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(
                        R.string.healthy_auto_deep_progress,
                        automaticState.candidateCount,
                        automaticState.testedCount,
                        automaticState.qualifiedCount,
                        automaticState.admittedCount,
                        automaticState.failedCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (automaticState.currentServers.isNotEmpty()) {
                    Text(
                        stringResource(
                            R.string.healthy_auto_deep_current,
                            automaticState.currentServers.joinToString(),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text(
                        stringResource(R.string.healthy_auto_deep_waiting),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = {
                        (automaticState.testedCount.toFloat() /
                            HealthyConnect.AUTOMATIC_DEEP_TEST_MAX_ATTEMPTS.toFloat()).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(
                    stringResource(
                        R.string.healthy_verified_manual_progress,
                        manualState.testedCount,
                        manualState.totalCount,
                        manualState.currentServer,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(
                    progress = {
                        if (manualState.totalCount > 0) {
                            manualState.testedCount.toFloat() / manualState.totalCount.toFloat()
                        } else 0f
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun HealthyCard(
    state: HealthyState,
    running: Boolean,
    palette: HomePalette,
    onMaintenanceClick: () -> Unit,
    deepTestState: AutomaticDeepTestState,
) {
    val failed = state.stage == HealthyStage.FAILED
    val progress = (state.poolCount.toFloat() / HealthyConnect.POOL_SIZE.toFloat()).coerceIn(0f, 1f)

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
                        "${state.poolCount} / ${HealthyConnect.POOL_SIZE} Healthy",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        statusShort(state),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (failed) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    onClick = onMaintenanceClick,
                    shape = RoundedCornerShape(22.dp),
                    color = palette.accentSoft
                ) {
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 88.dp, minHeight = 44.dp)
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (running) "Stop" else "Update",
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = if (failed) MaterialTheme.colorScheme.error else palette.accent,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
            if (!deepTestState.running) AutomaticDeepTestDetails(state = deepTestState)
        }
    }
}

@Composable
private fun AutomaticDeepTestDetails(state: AutomaticDeepTestState) {
    if (!state.running && !state.completed) return

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
            Text(
                stringResource(R.string.healthy_auto_deep_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                stringResource(
                    R.string.healthy_auto_deep_progress,
                    state.candidateCount,
                    state.testedCount,
                    state.qualifiedCount,
                    state.admittedCount,
                    state.failedCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (state.completed && state.candidateCount == 0) {
                Text(
                    stringResource(R.string.healthy_auto_deep_no_candidates),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (state.currentServers.isNotEmpty()) {
                Text(
                    stringResource(R.string.healthy_auto_deep_current, state.currentServers.joinToString()),
                    style = MaterialTheme.typography.bodySmall
                )
            } else if (state.running) {
                Text(
                    stringResource(R.string.healthy_auto_deep_waiting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.latestFailure?.let { failure ->
                val reason = if (failure == "qualification") {
                    stringResource(R.string.healthy_auto_deep_failure_qualification)
                } else {
                    failure.replace('_', ' ')
                }
                Text(
                    stringResource(R.string.healthy_auto_deep_failure, reason),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            LinearProgressIndicator(
                progress = {
                    (state.testedCount.toFloat() /
                        HealthyConnect.AUTOMATIC_DEEP_TEST_MAX_ATTEMPTS.toFloat()).coerceIn(0f, 1f)
                },
                modifier = Modifier.fillMaxWidth()
            )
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
