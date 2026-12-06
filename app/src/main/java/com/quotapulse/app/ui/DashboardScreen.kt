package com.quotapulse.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaAnalytics
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.ui.components.DotBar
import com.quotapulse.app.ui.components.DotNumber
import com.quotapulse.app.ui.components.DotSparkline
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.PillButton
import com.quotapulse.app.ui.components.QuotaEntry
import com.quotapulse.app.ui.components.fillFraction
import com.quotapulse.app.ui.components.isLow
import com.quotapulse.app.ui.components.numberColor
import com.quotapulse.app.ui.components.quotaEntries
import com.quotapulse.app.ui.components.shown
import com.quotapulse.app.ui.components.usageEta
import com.quotapulse.app.ui.components.staleSinceMs
import com.quotapulse.app.ui.components.RefreshGlyph
import com.quotapulse.app.ui.components.syncLabel
import com.quotapulse.app.data.network.RefreshStatus
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgDim
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.InkLine
import kotlinx.coroutines.delay
import java.util.Locale

private val Color333 = Color(0xFF333333)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    history: Map<String, List<QuotaHistoryPoint>>,
    viveEndsAtMs: Long,
    refreshStatus: RefreshStatus,
    onRefresh: () -> Unit,
    onLoadDemo: () -> Unit,
    onNavigateConnections: () -> Unit,
    onViveCta: () -> Unit,
    onExtendVive: () -> Unit
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(snapshot.lastSyncedEpochMs, viveEndsAtMs) { nowMs = System.currentTimeMillis() }

    val entries = quotaEntries(snapshot, settings.splitAntigravityGroups, nowMs)
    val allUnconfigured = snapshot.providers.values.all {
        it.status == ProviderStatus.NOT_CONFIGURED && it.windows.isEmpty()
    }
    val isRefreshing = refreshStatus.running
    val best = remember(snapshot, history, nowMs) { QuotaAnalytics.recommendBestProvider(snapshot, history, nowMs) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Mono(stringResource(R.string.home_header), bold = true, spacing = 2.sp)
            if (snapshot.isDemoData) {
                Spacer(Modifier.width(10.dp))
                Mono(stringResource(R.string.sample_badge), color = FgMuted, size = 10.sp)
            }
            Spacer(Modifier.weight(1f))
            val (sync, syncAlert) = syncLabel(refreshStatus.running, refreshStatus.finishedAtMs, refreshStatus.ok, snapshot.lastSyncedEpochMs)
            Mono(sync, color = if (syncAlert) Alert else if (isRefreshing) Fg else FgMuted, size = 10.sp, bold = isRefreshing || syncAlert)
            Spacer(Modifier.width(10.dp))
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(44.dp).border(1.dp, if (isRefreshing) Fg else Color333, CircleShape)
            ) {
                RefreshGlyph(spinning = isRefreshing, contentDescription = stringResource(R.string.home_refresh_a11y))
            }
        }

        if (allUnconfigured) {
            FirstRun(onConnect = onNavigateConnections, onSample = onLoadDemo)
            return@Column
        }

        PullToRefreshBox(isRefreshing = isRefreshing, onRefresh = onRefresh, modifier = Modifier.weight(1f)) {
            LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
                item {
                    Hero(entries, snapshot, settings, nowMs)
                    best?.let {
                        Spacer(Modifier.height(6.dp))
                        val eta = it.eta
                        Mono(
                            if (eta == null) {
                                stringResource(R.string.home_best_safe, it.bestLabel.uppercase(Locale.US), it.bestRemainingPercent)
                            } else {
                                stringResource(R.string.home_best_eta, it.bestLabel.uppercase(Locale.US), TimeFormatter.formatUsageEta(eta))
                            },
                            color = FgMuted,
                            size = 11.sp
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    HorizontalDivider(color = InkLine)
                }
                entries.forEach { entry ->
                    item(key = entry.label) {
                        EntryRow(
                            entry = entry,
                            settings = settings,
                            history = history,
                            nowMs = nowMs,
                            isRefreshing = isRefreshing,
                            expanded = expanded == entry.label,
                            onToggle = { expanded = if (expanded == entry.label) null else entry.label },
                            onLogin = onNavigateConnections
                        )
                        HorizontalDivider(color = InkLine)
                    }
                }
                item {
                    Spacer(Modifier.height(18.dp))
                    val active = viveEndsAtMs > nowMs
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            text = if (active) {
                                stringResource(R.string.home_vive_cta, TimeFormatter.formatViveClock(viveEndsAtMs - nowMs))
                            } else {
                                stringResource(R.string.home_vive_cta_idle)
                            },
                            onClick = onViveCta,
                            modifier = Modifier.weight(1f),
                            height = 48.dp
                        )
                        if (active) {
                            PillButton(stringResource(R.string.home_vive_extend), onExtendVive, primary = false, height = 48.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hero(entries: List<QuotaEntry>, snapshot: QuotaSnapshot, settings: AppSettings, nowMs: Long) {
    val lowest = entries.filter { it.w5h != null }.minByOrNull { it.w5h!!.remainingPercent }
    Column(modifier = Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Mono(
            text = if (lowest != null) stringResource(R.string.home_lowest_label, lowest.shortLabel) else stringResource(R.string.unit_5h),
            color = FgMuted,
            size = 10.sp
        )
        val w = lowest?.w5h
        DotNumber(
            text = w?.shown(settings)?.toString() ?: stringResource(R.string.state_none),
            size = 112.sp,
            color = numberColor(w, settings)
        )
        val reset = w?.let { TimeFormatter.formatWindowReset(it, nowMs) }.orEmpty()
        Mono(text = reset.ifBlank { " " }, color = FgMuted, size = 11.sp)
    }
}

@Composable
private fun EntryRow(
    entry: QuotaEntry,
    settings: AppSettings,
    history: Map<String, List<QuotaHistoryPoint>>,
    nowMs: Long,
    isRefreshing: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onLogin: () -> Unit
) {
    val q = entry.quota
    val needsLogin = q.status == ProviderStatus.UNAUTHENTICATED
    val none = entry.w5h == null && entry.w7d == null
    val hist5 = entry.w5h?.let { history[QuotaAnalytics.historyKey(q.provider, it.id)] }.orEmpty()
    val pace = entry.w5h?.let { QuotaAnalytics.evaluateWindowPace(it, hist5, nowMs) }
    val low = entry.w5h?.isLow(settings) == true
    val staleSince = entry.staleSinceMs(settings, nowMs)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = if (needsLogin) onLogin else onToggle)
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Mono(entry.label, bold = true, size = 12.sp, color = if (low) Alert else Fg)
                // Stale: last refresh failed or data is old → show its age (and why) instead of looking current.
                if (staleSince != null && !needsLogin) {
                    val why = q.errorMessage?.takeIf { q.status == ProviderStatus.STALE && it.length <= 28 }
                    Mono(
                        listOfNotNull(if (isRefreshing) "↻ …" else TimeFormatter.formatAgo(staleSince, nowMs), why).joinToString(" · "),
                        color = FgMuted,
                        size = 9.sp
                    )
                }
            }
            when {
                needsLogin -> Mono(stringResource(R.string.state_login), color = Alert, size = 11.sp, bold = true)
                none -> DotNumber(stringResource(R.string.state_none), 28.sp, color = Color333)
                else -> DotNumber(
                    entry.w5h?.shown(settings)?.toString() ?: stringResource(R.string.state_none),
                    28.sp,
                    color = if (staleSince != null && !low) FgMuted else numberColor(entry.w5h, settings)
                )
            }
        }
        if (!none) {
            DotBar(
                progress = entry.w5h?.fillFraction(settings) ?: 0f,
                fill = if (low) Alert else Fg,
                marker = pace?.markerFraction(settings.displayMetricMode)
            )
            Row {
                val r5 = entry.w5h?.let { TimeFormatter.formatWindowReset(it, nowMs) }.orEmpty()
                val eta = entry.usageEta(history, nowMs)?.let { TimeFormatter.formatUsageEta(it) }
                Mono("${stringResource(R.string.unit_5h)} $r5".trim(), color = FgMuted, size = 10.sp)
                if (eta != null) {
                    Spacer(Modifier.width(8.dp))
                    Mono(eta, color = Alert, size = 10.sp, bold = true)
                }
                Spacer(Modifier.weight(1f))
                entry.w7d?.let { w ->
                    Mono(TimeFormatter.formatWeekly(w.shown(settings), w, nowMs), color = FgMuted, size = 10.sp)
                }
            }
        }
        AnimatedVisibility(visible = expanded && !none) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                HistoryChart(stringResource(R.string.unit_5h), entry.w5h, hist5, settings)
                val hist7 = entry.w7d?.let { history[QuotaAnalytics.historyKey(q.provider, it.id)] }.orEmpty()
                HistoryChart("WK", entry.w7d, hist7, settings)
            }
        }
    }
}

@Composable
private fun HistoryChart(label: String, window: QuotaWindow?, points: List<QuotaHistoryPoint>, settings: AppSettings) {
    if (window == null || points.size < 2) return
    val values = points.map { p ->
        val used = p.usedPercent.coerceIn(0.0, 100.0)
        val shown = if (settings.displayMetricMode == DisplayMetricMode.REMAINING) 100.0 - used else used
        (shown / 100.0).toFloat()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            Mono(label, color = FgMuted, size = 10.sp, modifier = Modifier.weight(1f))
            Mono(
                "${TimeFormatter.formatClockTime(points.first().epochMs)} → ${TimeFormatter.formatClockTime(points.last().epochMs)}",
                color = FgMuted,
                size = 10.sp
            )
        }
        DotSparkline(values, fill = FgDim)
    }
}

@Composable
private fun FirstRun(onConnect: () -> Unit, onSample: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(bottom = 24.dp)) {
        Spacer(Modifier.weight(1f))
        HorizontalDivider(color = InkLine)
        listOf("GPT", "CLAUDE", "GEMINI").forEach { name ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Mono(name, bold = true, size = 12.sp, modifier = Modifier.weight(1f))
                DotNumber(stringResource(R.string.state_none), 40.sp, color = Color333)
            }
            HorizontalDivider(color = InkLine)
        }
        Spacer(Modifier.weight(1f))
        PillButton(stringResource(R.string.onboard_connect), onConnect, Modifier.fillMaxWidth(), height = 52.dp)
        Spacer(Modifier.height(8.dp))
        PillButton(stringResource(R.string.onboard_sample), onSample, Modifier.fillMaxWidth(), primary = false, height = 48.dp)
    }
}
