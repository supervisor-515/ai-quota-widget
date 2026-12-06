package com.quotapulse.app.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.QuotaAnalytics
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.UsageAnalysis
import com.quotapulse.app.data.model.UsageLog
import com.quotapulse.app.data.model.usageSeries
import com.quotapulse.app.ui.components.DotBar
import com.quotapulse.app.ui.components.DotNumber
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.Segmented
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgDim
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.InkLine
import com.quotapulse.app.ui.theme.InkTrack
import com.quotapulse.app.ui.theme.MonoFont
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

private val WEEKDAYS = listOf("월", "화", "수", "목", "금", "토", "일")
private val DotMid = Color(0xFF555555)

/**
 * Usage analytics: when and how much you use each service, from the 90-day hourly usage log.
 * USAGE = % of the 5H window consumed; TIME = minutes of active use.
 */
@Composable
fun AnalyticsScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    history: Map<String, List<QuotaHistoryPoint>>,
    usageLog: UsageLog
) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var service by rememberSaveable { mutableStateOf<String?>(null) }
    var metricTime by rememberSaveable { mutableStateOf(true) }
    val metric = if (metricTime) UsageAnalysis.Companion.Metric.TIME else UsageAnalysis.Companion.Metric.USAGE
    val nowMs = remember(usageLog, snapshot) { System.currentTimeMillis() }
    val a = remember(usageLog, service, days, metric, nowMs) { UsageAnalysis.compute(usageLog, service, days, metric, nowMs) }
    val unit: (Double) -> String = { v -> if (metricTime) durationLabel(v) else pct(v) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp)
    ) {
        item {
            Row {
                Mono(stringResource(R.string.an_header), bold = true, spacing = 2.sp, modifier = Modifier.weight(1f))
                if (!snapshot.isDemoData && usageLog.firstSampleMs > 0L && a.coveredDays < days) {
                    Mono(stringResource(R.string.an_collecting, a.coveredDays), color = FgMuted, size = 10.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            Segmented(listOf(7 to "7D", 30 to "30D", 90 to "90D"), days) { days = it }
            Spacer(Modifier.height(8.dp))
            Segmented(
                listOf<Pair<String?, String>>(null to stringResource(R.string.an_all)) +
                    UsageLog.ALL_SERIES.map { it to shortSeries(it) },
                service
            ) { service = it }
            Spacer(Modifier.height(8.dp))
            Segmented(
                listOf(true to stringResource(R.string.an_metric_time), false to stringResource(R.string.an_metric_usage)),
                metricTime
            ) { metricTime = it }
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = InkLine)
        }

        if (!a.hasData) {
            item {
                Spacer(Modifier.height(28.dp))
                Mono(stringResource(R.string.an_empty), color = FgMuted, size = 11.sp)
                Spacer(Modifier.height(28.dp))
                HorizontalDivider(color = InkLine)
            }
        } else {
            // ── Summary ─────────────────────────────────────────────────────
            item {
                Spacer(Modifier.height(16.dp))
                StatRow(
                    stringResource(R.string.an_total_time) to durationLabel(a.activeMinutes),
                    stringResource(R.string.an_per_day) to durationLabel(a.avgActiveMinutesPerDay)
                )
                StatRow(
                    stringResource(R.string.an_used_5h) to pct(a.total5h),
                    stringResource(R.string.an_used_wk) to pct(a.totalWk)
                )
                StatRow(
                    stringResource(R.string.an_rate) to (a.ratePerActiveHour?.let { String.format(Locale.US, "%.1f", it) } ?: "--"),
                    stringResource(R.string.an_active_days) to "${a.activeDays}/${a.coveredDays}D"
                )
                StatRow(
                    stringResource(R.string.an_peak_hour) to (a.peakHour?.let { String.format(Locale.US, "%02d–%02d", it, (it + 1) % 24) } ?: "--"),
                    stringResource(R.string.an_peak_day) to (a.peakWeekday?.let { WEEKDAYS[it] } ?: "--")
                )
                StatRow(
                    stringResource(R.string.an_depl_5h) to "${a.depletions5h}×",
                    stringResource(R.string.an_depl_wk) to "${a.depletionsWk}×",
                    alertSecond = a.depletionsWk > 0,
                    alertFirst = a.depletions5h > 0
                )
                StatRow(stringResource(R.string.an_streak) to durationLabel(a.longestStreakMinutes), null)
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = InkLine)
            }

            // ── By hour of day ──────────────────────────────────────────────
            item {
                Section(stringResource(R.string.an_by_hour), a.peakHour?.let { "PEAK ${unit(a.byHour[it])}" })
                DotColumns(a.byHour, rows = 8, highlight = a.peakHour)
                Spacer(Modifier.height(4.dp))
                AxisLabels(listOf("00", "06", "12", "18", "24"))
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = InkLine)
            }

            // ── Weekday × hour heatmap ──────────────────────────────────────
            item {
                Section(stringResource(R.string.an_heat), null)
                Heatmap(a.heat)
                Spacer(Modifier.height(4.dp))
                Row {
                    Spacer(Modifier.width(18.dp))
                    AxisLabels(listOf("00", "06", "12", "18", "24"), Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                val maxWd = a.byWeekday.maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
                WEEKDAYS.forEachIndexed { i, d ->
                    Row(modifier = Modifier.padding(vertical = 3.dp)) {
                        Mono(d, color = if (i == a.peakWeekday) Fg else FgMuted, size = 10.sp, modifier = Modifier.width(18.dp))
                        DotBar(
                            progress = (a.byWeekday[i] / maxWd).toFloat(),
                            modifier = Modifier.weight(1f).padding(top = 3.dp),
                            fill = if (i == a.peakWeekday) Fg else FgDim
                        )
                        Spacer(Modifier.width(10.dp))
                        Mono(unit(a.byWeekday[i]), color = FgMuted, size = 10.sp, modifier = Modifier.width(48.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = InkLine)
            }

            // ── Daily ───────────────────────────────────────────────────────
            item {
                val maxDay = a.daily.indices.maxByOrNull { a.daily[it] }
                Section(stringResource(R.string.an_daily), maxDay?.let { "MAX ${unit(a.daily[it])}" })
                DotColumns(a.daily, rows = 6, highlight = null, last = true)
                Spacer(Modifier.height(4.dp))
                AxisLabels(listOf("-${days - 1}D", "TODAY"))
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = InkLine)
            }

            // ── Share between services (ALL only) ───────────────────────────
            if (service == null && a.share.size > 1) {
                item {
                    Section(stringResource(R.string.an_share), null)
                    a.share.forEach { (key, frac) ->
                        Row(modifier = Modifier.padding(vertical = 5.dp)) {
                            Mono(shortSeries(key), bold = true, size = 10.sp, modifier = Modifier.width(56.dp))
                            DotBar(progress = frac.toFloat(), modifier = Modifier.weight(1f).padding(top = 3.dp))
                            Spacer(Modifier.width(10.dp))
                            Mono("${(frac * 100).roundToInt()}%", color = FgMuted, size = 10.sp, modifier = Modifier.width(36.dp))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = InkLine)
                }
            }
        }

        // ── Pace right now + what "쓰면 소진" means ─────────────────────────────
        item {
            Section(stringResource(R.string.an_now), null)
            val rows = usageSeries(snapshot, nowMs).filter { service == null || it.label == service }
                .filter { it.w5h != null || it.w7d != null }
            rows.forEach { s ->
                val rate = s.w5h?.let { QuotaAnalytics.windowActiveRate(s.quota.provider, it, history, nowMs) }
                val eta = QuotaAnalytics.usageEta(s.quota.provider, s.w5h, s.w7d, history, nowMs)
                Row(modifier = Modifier.padding(vertical = 6.dp)) {
                    Mono(shortSeries(s.label), bold = true, size = 10.sp, modifier = Modifier.width(56.dp))
                    Mono(
                        rate?.let { String.format(Locale.US, "%.0f%%/H", it) } ?: "--",
                        color = FgMuted,
                        size = 10.sp,
                        modifier = Modifier.width(64.dp)
                    )
                    Mono(
                        eta?.let { TimeFormatter.formatUsageEta(it) } ?: if (rate != null) stringResource(R.string.an_safe) else "--",
                        color = if (eta != null) Alert else FgMuted,
                        bold = eta != null,
                        size = 10.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            // The one explanatory line in the app: the forecast label is easy to misread without it.
            Text(
                text = stringResource(R.string.an_eta_legend),
                color = FgMuted,
                fontFamily = MonoFont,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }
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
private fun DotColumns(values: DoubleArray, rows: Int, highlight: Int?, last: Boolean = false, pitch: Dp = 7.dp) {
    val max = values.maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
    Canvas(modifier = Modifier.fillMaxWidth().height(pitch * rows)) {
        val n = values.size.coerceAtLeast(1)
        val colW = size.width / n
        val step = pitch.toPx()
        val radius = minOf(step, colW) * 0.3f
        for (c in 0 until n) {
            val lit = if (values[c] > 0.0) ((values[c] / max) * rows).roundToInt().coerceIn(1, rows) else 0
            val on = when {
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

/** 7 × 24 dot matrix; brightness steps with usage (4 levels, relative to the busiest cell). */
@Composable
private fun Heatmap(heat: Array<DoubleArray>) {
    val max = heat.maxOf { row -> row.maxOrNull() ?: 0.0 }.takeIf { it > 0.0 } ?: 1.0
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        heat.forEachIndexed { wd, row ->
            Row {
                Mono(WEEKDAYS[wd], color = FgMuted, size = 9.sp, spacing = 0.sp, modifier = Modifier.width(18.dp))
                Canvas(modifier = Modifier.weight(1f).height(9.dp)) {
                    val colW = size.width / 24f
                    val radius = minOf(colW, size.height) * 0.36f
                    for (h in 0 until 24) {
                        val f = row[h] / max
                        val c = when {
                            row[h] <= 0.0 -> InkTrack
                            f < 0.25 -> DotMid
                            f < 0.6 -> FgDim
                            else -> Fg
                        }
                        drawCircle(c, radius, Offset(colW * h + colW / 2f, size.height / 2f))
                    }
                }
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

/** Minutes → "42H10" / "0H35". */
private fun durationLabel(minutes: Double): String {
    val m = floor(minutes).toLong().coerceAtLeast(0L)
    return String.format(Locale.US, "%dH%02d", m / 60L, m % 60L)
}

private fun pct(v: Double): String = "${v.roundToInt()}%"
