package com.quotapulse.app.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.ServiceOverview
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.UsageAnalysis
import com.quotapulse.app.data.model.UsageLog
import com.quotapulse.app.data.model.WeeklyPaceVerdict
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.model.computeServiceOverviews
import com.quotapulse.app.ui.components.DotBar
import com.quotapulse.app.ui.components.DotNumber
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.Segmented
import com.quotapulse.app.ui.components.fillFraction
import com.quotapulse.app.ui.components.isLow
import com.quotapulse.app.ui.components.shown
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgDim
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.InkLine
import com.quotapulse.app.ui.theme.InkTrack
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

private val WEEKDAYS = listOf("월", "화", "수", "목", "금", "토", "일")

/**
 * Usage analytics:
 * 1) Per-service weekly pace & bottleneck comparison (no cross-service percentage summing).
 * 2) Single-service 5h consumption cycles, daily depletion highlights, peak hours, and 0%-wall log.
 */
@Composable
fun AnalyticsScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    @Suppress("UNUSED_PARAMETER") history: Map<String, List<QuotaHistoryPoint>>,
    usageLog: UsageLog
) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var selectedService by rememberSaveable { mutableStateOf<String?>(null) }
    val nowMs = remember(usageLog, snapshot) { System.currentTimeMillis() }
    val zone = remember { ZoneId.systemDefault() }

    val overviews = remember(snapshot, usageLog, settings.splitAntigravityGroups, days, nowMs, zone) {
        computeServiceOverviews(snapshot, usageLog, settings.splitAntigravityGroups, days, nowMs, zone)
    }
    val coveredDays = remember(usageLog.firstSampleMs, days, nowMs, zone) {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val startDate = today.minusDays((days - 1).toLong())
        val firstDay = if (usageLog.firstSampleMs > 0L) {
            Instant.ofEpochMilli(usageLog.firstSampleMs).atZone(zone).toLocalDate()
        } else {
            today
        }
        (today.toEpochDay() - maxOf(firstDay, startDate).toEpochDay() + 1).toInt().coerceIn(1, days)
    }

    val availableKeys = overviews.map { it.seriesKey }
    val defaultKey = overviews
        .maxWithOrNull(compareBy<ServiceOverview>({ it.periodTotal5h }, { it.totalDepletions }))
        ?.seriesKey ?: overviews.firstOrNull()?.seriesKey
    val activeKey = selectedService?.takeIf { it in availableKeys } ?: defaultKey
    val detail = remember(usageLog, activeKey, days, nowMs, zone) {
        activeKey?.let {
            UsageAnalysis.compute(usageLog, it, days, UsageAnalysis.Companion.Metric.USAGE, nowMs, zone)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Mono(stringResource(R.string.an_header), bold = true, spacing = 2.sp, modifier = Modifier.weight(1f))
                when {
                    snapshot.isDemoData -> Mono(stringResource(R.string.sample_badge), color = FgMuted, size = 10.sp)
                    usageLog.firstSampleMs > 0L && coveredDays < days ->
                        Mono(stringResource(R.string.an_collecting, coveredDays), color = FgMuted, size = 10.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            Segmented(listOf(7 to "7D", 30 to "30D", 90 to "90D"), days) { days = it }
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = InkLine)
        }

        if (overviews.isEmpty() || activeKey == null || detail == null) {
            item {
                Spacer(Modifier.height(28.dp))
                Mono(stringResource(R.string.an_empty), color = FgMuted, size = 11.sp)
                Spacer(Modifier.height(28.dp))
                HorizontalDivider(color = InkLine)
            }
        } else {

            // ── Tier 1: Per-service weekly pace & bottleneck comparison ─────────
            item {
                Section(stringResource(R.string.an_pace_header), "WK · ${days}D")
            }
            overviews.forEach { ov ->
                item(key = "ov_${ov.seriesKey}") {
                    ServicePaceRow(
                        ov = ov,
                        selected = ov.seriesKey == activeKey,
                        settings = settings,
                        nowMs = nowMs,
                        onClick = { selectedService = ov.seriesKey }
                    )
                    HorizontalDivider(color = InkLine)
                }
            }

            // ── Tier 2: Single-service detail ─────────────────────────────────
            item {
                Spacer(Modifier.height(16.dp))
                if (overviews.size > 1) {
                    Segmented(
                        options = overviews.map { it.seriesKey to shortSeries(it.seriesKey) },
                        selected = activeKey,
                        onSelect = { selectedService = it }
                    )
                } else {
                    Mono(activeKey, bold = true, size = 11.sp)
                }
                Spacer(Modifier.height(12.dp))
            }

            if (!detail.hasAnyActivity) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Mono(stringResource(R.string.an_service_empty), color = FgMuted, size = 11.sp)
                    Spacer(Modifier.height(20.dp))
                    HorizontalDivider(color = InkLine)
                }
            } else {
                item {
                    StatRow(
                        stringResource(R.string.an_cycles_5h) to "${formatCycles(detail.cycles5h)}×",
                        stringResource(R.string.an_daily_avg_5h) to pct(detail.avg5hPerCoveredDay)
                    )
                    StatRow(
                        stringResource(R.string.an_depl_5h) to "${detail.depletions5h}×",
                        stringResource(R.string.an_depl_wk) to "${detail.depletionsWk}×",
                        alertFirst = detail.depletions5h > 0,
                        alertSecond = detail.depletionsWk > 0
                    )
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(color = InkLine)
                }

                item {
                    val maxDayVal = detail.daily.maxOrNull()?.takeIf { it > 0.0 }
                    Section(stringResource(R.string.an_daily), maxDayVal?.let { "MAX ${pct(it)}" })
                    DotColumns(
                        values = detail.daily,
                        rows = 6,
                        highlight = null,
                        last = true,
                        alertIndices = detail.depletionDayIndices
                    )
                    Spacer(Modifier.height(4.dp))
                    AxisLabels(listOf("-${days - 1}D", "TODAY"))
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = InkLine)
                }

                item {
                    val peakCaption = when {
                        detail.peakWeekday != null && detail.peakHour != null ->
                            String.format(
                                Locale.US,
                                "PEAK %s · %02d–%02d",
                                WEEKDAYS[detail.peakWeekday],
                                detail.peakHour,
                                (detail.peakHour + 1) % 24
                            )
                        detail.peakHour != null ->
                            String.format(Locale.US, "PEAK %02d–%02d", detail.peakHour, (detail.peakHour + 1) % 24)
                        else -> null
                    }
                    Section(stringResource(R.string.an_by_hour), peakCaption)
                    DotColumns(values = detail.byHour, rows = 6, highlight = detail.peakHour)
                    Spacer(Modifier.height(4.dp))
                    AxisLabels(listOf("00", "06", "12", "18", "24"))
                    Spacer(Modifier.height(16.dp))
                }

                if (detail.recentDepletions.isNotEmpty()) {
                    item {
                        HorizontalDivider(color = InkLine)
                        Section(stringResource(R.string.an_depl_log), "${detail.recentDepletions.size}×")
                        detail.recentDepletions.take(5).forEach { ev ->
                            val dt = Instant.ofEpochMilli(ev.epochMs).atZone(zone)
                            val whenText = String.format(
                                Locale.US,
                                "%02d/%02d %s · %02d:%02d",
                                dt.monthValue,
                                dt.dayOfMonth,
                                WEEKDAYS[dt.dayOfWeek.value - 1],
                                dt.hour,
                                dt.minute
                            )
                            val kindLabel = stringResource(
                                if (ev.kind == WindowKind.WEEKLY) R.string.an_depl_event_wk else R.string.an_depl_event_5h
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Mono(kindLabel, color = Alert, bold = true, size = 10.sp, modifier = Modifier.weight(1f))
                                Mono(whenText, color = FgMuted, size = 10.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServicePaceRow(
    ov: ServiceOverview,
    selected: Boolean,
    settings: AppSettings,
    nowMs: Long,
    onClick: () -> Unit
) {
    val (verdictLabel, verdictColor) = paceBadge(ov, settings, nowMs)
    val barWin = ov.w7d ?: ov.w5h

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Mono(
                text = if (selected) "● ${ov.seriesKey}" else ov.seriesKey,
                bold = true,
                size = 12.sp,
                color = if (ov.isAlert) Alert else Fg,
                modifier = Modifier.weight(1f)
            )
            Mono(
                text = verdictLabel,
                color = verdictColor,
                bold = ov.isAlert || ov.verdict == WeeklyPaceVerdict.ON_TRACK,
                size = 11.sp
            )
        }
        if (barWin != null) {
            DotBar(
                progress = barWin.fillFraction(settings),
                fill = if (ov.isAlert || barWin.isLow(settings)) Alert else if (selected) Fg else FgDim,
                marker = if (ov.w7d != null) ov.paceInfo?.markerFraction(settings.displayMetricMode) else null
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val leftMeta = ov.w7d?.let { TimeFormatter.formatWeekly(it.shown(settings), it, nowMs) }
                ?: ov.w5h?.let { "5H ${it.shown(settings)} ${TimeFormatter.formatWindowReset(it, nowMs)}".trim() }
                ?: stringResource(R.string.state_none)
            Mono(leftMeta, color = FgMuted, size = 10.sp)
            Spacer(Modifier.weight(1f))
            Mono(stringResource(R.string.an_cycles_meta, formatCycles(ov.cycles5h)), color = FgMuted, size = 10.sp)
            Spacer(Modifier.width(8.dp))
            Mono(
                text = if (ov.totalDepletions > 0) {
                    stringResource(R.string.an_depl_meta_alert, ov.totalDepletions)
                } else {
                    stringResource(R.string.an_depl_meta, 0)
                },
                color = if (ov.totalDepletions > 0) Alert else FgMuted,
                bold = ov.totalDepletions > 0,
                size = 10.sp
            )
        }
    }
}

@Composable
private fun paceBadge(ov: ServiceOverview, settings: AppSettings, nowMs: Long): Pair<String, Color> =
    when (ov.verdict) {
        WeeklyPaceVerdict.DEPLETED -> stringResource(R.string.an_pace_depleted) to Alert
        WeeklyPaceVerdict.OVER_PACE -> {
            val delta = ov.paceDeltaPctPoints ?: 0
            val label = if (delta > 0) {
                stringResource(R.string.an_pace_over_delta, delta)
            } else {
                stringResource(R.string.an_pace_over_high, ov.w7d?.shown(settings) ?: 0)
            }
            label to Alert
        }
        WeeklyPaceVerdict.ON_TRACK ->
            stringResource(R.string.an_pace_on_track, formatSignedPctPoints(ov.paceDeltaPctPoints ?: 0)) to Fg
        WeeklyPaceVerdict.HEADROOM ->
            stringResource(R.string.an_pace_headroom, ov.paceDeltaPctPoints ?: 0) to FgMuted
        WeeklyPaceVerdict.UNKNOWN -> {
            val label = ov.w7d?.let { TimeFormatter.formatWeekly(it.shown(settings), it, nowMs) }
                ?: ov.w5h?.let { "5H ${it.shown(settings)}%" }
                ?: stringResource(R.string.state_none)
            label to FgMuted
        }
    }

@Composable
private fun Section(title: String, right: String?) {
    Spacer(Modifier.height(16.dp))
    Row {
        Mono(title, bold = true, size = 11.sp, modifier = Modifier.weight(1f))
        if (right != null) Mono(right, color = FgMuted, size = 10.sp)
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun StatRow(
    first: Pair<String, String>,
    second: Pair<String, String>?,
    alertFirst: Boolean = false,
    alertSecond: Boolean = false
) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        StatCell(first.first, first.second, alertFirst, Modifier.weight(1f))
        if (second != null) StatCell(second.first, second.second, alertSecond, Modifier.weight(1f))
        else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun StatCell(label: String, value: String, alert: Boolean, modifier: Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Mono(label, color = FgMuted, size = 10.sp)
        DotNumber(value, 24.sp, color = if (alert) Alert else Fg)
    }
}

/** Exactly one dot column per value (24 hours, N days), lit bottom-up relative to the max. */
@Composable
private fun DotColumns(
    values: DoubleArray,
    rows: Int,
    highlight: Int?,
    last: Boolean = false,
    alertIndices: Set<Int> = emptySet(),
    pitch: Dp = 7.dp
) {
    val max = values.maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
    Canvas(modifier = Modifier.fillMaxWidth().height(pitch * rows)) {
        val n = values.size.coerceAtLeast(1)
        val colW = size.width / n
        val step = pitch.toPx()
        val radius = minOf(step, colW) * 0.3f
        for (c in 0 until n) {
            val isAlertDay = c in alertIndices
            val lit = when {
                values[c] > 0.0 -> ((values[c] / max) * rows).roundToInt().coerceIn(1, rows)
                isAlertDay -> 1
                else -> 0
            }
            val on = when {
                isAlertDay -> Alert
                c == highlight -> Fg
                last && c == n - 1 -> Fg
                else -> FgDim
            }
            for (r in 0 until rows) {
                drawCircle(
                    color = if (r < lit) on else InkTrack,
                    radius = radius,
                    center = Offset(colW * c + colW / 2f, size.height - (step * r + step / 2f))
                )
            }
        }
    }
}

@Composable
private fun AxisLabels(labels: List<String>, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach { Mono(it, color = FgMuted, size = 9.sp, spacing = 0.sp) }
    }
}

private fun shortSeries(key: String): String = when (key) {
    UsageLog.GPT -> "GPT"
    UsageLog.CLAUDE -> "CLD"
    UsageLog.GEMINI -> "GEM"
    UsageLog.AGY_CGPT -> "C/GPT"
    else -> key
}

private fun formatCycles(cycles: Double): String = String.format(Locale.US, "%.1f", cycles)

private fun formatSignedPctPoints(delta: Int): String =
    if (delta > 0) "+${delta}%p" else "${delta}%p"

private fun pct(v: Double): String = "${v.roundToInt()}%"
