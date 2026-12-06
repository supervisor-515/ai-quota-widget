package com.quotapulse.app.ui.standby

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.ui.components.DotBar
import com.quotapulse.app.ui.components.DotNumber
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.QuotaEntry
import com.quotapulse.app.ui.components.fillFraction
import com.quotapulse.app.ui.components.headlineEntries
import com.quotapulse.app.ui.components.isLow
import com.quotapulse.app.ui.components.numberColor
import com.quotapulse.app.ui.components.shown
import com.quotapulse.app.ui.components.usageEta
import com.quotapulse.app.ui.components.staleSinceMs
import com.quotapulse.app.ui.components.RefreshGlyph
import com.quotapulse.app.ui.components.syncLabel
import com.quotapulse.app.data.model.UsageEta
import com.quotapulse.app.data.network.RefreshStatus
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.DotFont
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgDim
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.Ink
import kotlinx.coroutines.delay

private val Divider = Color(0xFF222222)
private val TrackDark = Color(0xFF2A2A2A)

@Composable
fun StandbyScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    history: Map<String, List<QuotaHistoryPoint>>,
    refreshStatus: RefreshStatus,
    viveEndsAtMs: Long,
    onRefresh: () -> Unit,
    onStartVive: () -> Unit,
    onStopVive: () -> Unit,
    onClose: () -> Unit
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L - (nowMs % 1_000L))
        }
    }

    var showControls by remember { mutableStateOf(true) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var nightMode by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showControls, touchedAt) {
        if (showControls) {
            delay(4_000L)
            showControls = false
        }
    }

    // Burn-in protection: drift a few dp every minute.
    val minute = (nowMs / 60_000L).toInt()
    val driftX = listOf(0, 3, 1, -2, -3, 2)[minute % 6]
    val driftY = listOf(0, -2, 2, 1, -1, 0)[minute % 6]

    val viveActive = viveEndsAtMs > nowMs
    val entries = headlineEntries(snapshot, nowMs)
    val dim by animateFloatAsState(if (nightMode) 0.6f else 1f, tween(600), label = "dim")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                showControls = !showControls
                touchedAt = System.currentTimeMillis()
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .offset(driftX.dp, driftY.dp)
                .alpha(dim)
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    if (nightMode) drawRect(Color(0xFFFF3B30), blendMode = BlendMode.Modulate)
                }
                .padding(horizontal = 28.dp, vertical = 18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Mono(TimeFormatter.formatClockTime(nowMs), size = 20.sp, bold = true, spacing = 1.sp)
                Spacer(Modifier.width(14.dp))
                if (viveActive) {
                    Mono(
                        stringResource(R.string.vive_badge, TimeFormatter.formatViveClock(viveEndsAtMs - nowMs)),
                        color = FgMuted,
                        size = 11.sp
                    )
                }
                Spacer(Modifier.weight(1f))
                // Refresh feedback that is visible even with the control bar hidden.
                val (sync, syncAlert) = syncLabel(refreshStatus.running, refreshStatus.finishedAtMs, refreshStatus.ok, snapshot.lastSyncedEpochMs)
                if (refreshStatus.running) {
                    RefreshGlyph(spinning = true, tint = Fg, size = 13.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Mono(sync, color = if (syncAlert) Alert else if (refreshStatus.running) Fg else FgMuted, size = 11.sp, bold = refreshStatus.running || syncAlert)
                Spacer(Modifier.width(14.dp))
                Mono(stringResource(R.string.metric_remaining) + " / " + stringResource(R.string.unit_5h), color = FgMuted, size = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                entries.forEachIndexed { index, entry ->
                    Panel(
                        entry = entry,
                        settings = settings,
                        nowMs = nowMs,
                        eta = entry.usageEta(history, nowMs),
                        staleSince = entry.staleSinceMs(settings, nowMs),
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    if (index < entries.lastIndex) {
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Divider))
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(400)),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 18.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE6151515))
                    .border(1.dp, Divider, RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier.size(44.dp).clip(CircleShape).clickable {
                        touchedAt = System.currentTimeMillis(); onRefresh()
                    },
                    contentAlignment = Alignment.Center
                ) {
                    RefreshGlyph(spinning = refreshStatus.running, size = 20.dp, contentDescription = stringResource(R.string.standby_menu_refresh))
                }
                ControlButton(Icons.Default.Bolt, stringResource(R.string.standby_menu_vive), tint = if (viveActive) Fg else FgMuted) {
                    touchedAt = System.currentTimeMillis()
                    if (viveActive) onStopVive() else onStartVive()
                }
                ControlButton(
                    if (nightMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                    stringResource(R.string.standby_menu_night)
                ) {
                    touchedAt = System.currentTimeMillis(); nightMode = !nightMode
                }
                ControlButton(Icons.Default.Close, stringResource(R.string.standby_menu_close), onClick = onClose)
            }
        }
    }
}

@Composable
private fun Panel(entry: QuotaEntry, settings: AppSettings, nowMs: Long, eta: UsageEta?, staleSince: Long?, modifier: Modifier = Modifier) {
    val w5h = entry.w5h
    val low = w5h?.isLow(settings) == true
    val needsLogin = entry.quota.status == ProviderStatus.UNAUTHENTICATED
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.padding(horizontal = 22.dp, vertical = 8.dp)) {
        // One font size for every panel, sized so the widest value ("100") fits the column.
        val numSize = with(density) {
            val target = maxHeight.toPx() * 0.42f
            val probe = measurer.measure(
                "100",
                TextStyle(fontFamily = DotFont, fontWeight = FontWeight.Black, fontSize = target.toSp())
            )
            val fit = (maxWidth.toPx() * 0.92f) / probe.size.width.coerceAtLeast(1)
            (target * fit.coerceAtMost(1f)).toSp()
        }
        val numBoxHeight = with(density) { numSize.toDp() }
        Column(modifier = Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Mono(
                    text = if (low || needsLogin) "${entry.label} ●" else entry.label,
                    bold = true,
                    size = 12.sp,
                    spacing = 2.sp,
                    color = if (low || needsLogin) Alert else Fg
                )
                if (staleSince != null && !needsLogin) {
                    Spacer(Modifier.width(10.dp))
                    Mono(TimeFormatter.formatAgo(staleSince, nowMs), color = FgMuted, size = 11.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            Box(modifier = Modifier.fillMaxWidth().height(numBoxHeight), contentAlignment = Alignment.BottomStart) {
                if (needsLogin) {
                    Mono(stringResource(R.string.state_login), color = Alert, size = 18.sp, bold = true)
                } else {
                    DotNumber(
                        text = w5h?.shown(settings)?.toString() ?: stringResource(R.string.state_none),
                        size = numSize,
                        color = when {
                            w5h == null -> Color(0xFF333333)
                            staleSince != null && !low -> FgMuted
                            else -> numberColor(w5h, settings)
                        }
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            DotBar(progress = w5h?.fillFraction(settings) ?: 0f, fill = if (low) Alert else Fg, track = TrackDark, pitch = 8.dp)
            Spacer(Modifier.height(12.dp))
            val r5 = w5h?.let { TimeFormatter.formatWindowReset(it, nowMs) }.orEmpty()
            Mono(r5.ifBlank { " " }, color = FgMuted, size = 12.sp)
            entry.w7d?.let { w7 ->
                Spacer(Modifier.height(6.dp))
                Mono(TimeFormatter.formatWeekly(w7.shown(settings), w7, nowMs), color = FgMuted, size = 12.sp)
            }
            if (eta != null && !needsLogin) {
                Spacer(Modifier.height(6.dp))
                Mono(TimeFormatter.formatUsageEta(eta), color = Alert, size = 12.sp, bold = true)
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ControlButton(icon: ImageVector, description: String, tint: Color = Fg, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
    }
}
