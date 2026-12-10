package com.quotapulse.app.data.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One service row as the analytics see it: GPT / CLAUDE / GEMINI / AGY C/GPT. */
data class UsageSeries(
    val label: String,
    val quota: ProviderQuota,
    val w5h: QuotaWindow?,
    val w7d: QuotaWindow?
)

fun usageSeries(snapshot: QuotaSnapshot, nowMs: Long = System.currentTimeMillis()): List<UsageSeries> {
    val gpt = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs)
    val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs)
    val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs)
    val hasCgpt = agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT") != null || agy.windowFor(WindowKind.WEEKLY, "Claude/GPT") != null
    return buildList {
        add(UsageSeries(UsageLog.GPT, gpt, gpt.windowFor(WindowKind.FIVE_HOUR), gpt.windowFor(WindowKind.WEEKLY)))
        add(UsageSeries(UsageLog.CLAUDE, claude, claude.windowFor(WindowKind.FIVE_HOUR), claude.windowFor(WindowKind.WEEKLY)))
        add(
            UsageSeries(
                UsageLog.GEMINI, agy,
                agy.windowFor(WindowKind.FIVE_HOUR, "Gemini") ?: agy.windowFor(WindowKind.FIVE_HOUR).takeIf { !hasCgpt },
                agy.windowFor(WindowKind.WEEKLY, "Gemini") ?: agy.windowFor(WindowKind.WEEKLY).takeIf { !hasCgpt }
            )
        )
        if (hasCgpt) {
            add(UsageSeries(UsageLog.AGY_CGPT, agy, agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT"), agy.windowFor(WindowKind.WEEKLY, "Claude/GPT")))
        }
    }
}

enum class WeeklyPaceVerdict {
    DEPLETED,
    OVER_PACE,
    ON_TRACK,
    HEADROOM,
    UNKNOWN
}

data class DepletionEvent(
    val series: String,
    val kind: WindowKind,
    val epochMs: Long
)

data class ServiceOverview(
    val seriesKey: String,
    val quota: ProviderQuota,
    val w5h: QuotaWindow?,
    val w7d: QuotaWindow?,
    val paceInfo: WindowPaceInfo?,
    val paceDeltaPctPoints: Int?,
    val verdict: WeeklyPaceVerdict,
    val periodTotal5h: Double,
    val periodTotalWk: Double,
    val depletions5h: Int,
    val depletionsWk: Int
) {
    val cycles5h: Double get() = periodTotal5h / 100.0
    val totalDepletions: Int get() = depletions5h + depletionsWk
    val isAlert: Boolean get() = verdict == WeeklyPaceVerdict.DEPLETED || verdict == WeeklyPaceVerdict.OVER_PACE
}

fun computeServiceOverviews(
    snapshot: QuotaSnapshot,
    log: UsageLog,
    splitAntigravity: Boolean,
    days: Int,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault()
): List<ServiceOverview> {
    val hourMs = 3_600_000L
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val startDate = today.minusDays((days - 1).toLong())
    val startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli()

    val gpt = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs)
    val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs)
    val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs)
    val hasCgpt = agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT") != null ||
        agy.windowFor(WindowKind.WEEKLY, "Claude/GPT") != null

    val candidates = buildList {
        add(UsageSeries(UsageLog.GPT, gpt, gpt.windowFor(WindowKind.FIVE_HOUR), gpt.windowFor(WindowKind.WEEKLY)))
        add(UsageSeries(UsageLog.CLAUDE, claude, claude.windowFor(WindowKind.FIVE_HOUR), claude.windowFor(WindowKind.WEEKLY)))
        if (splitAntigravity) {
            add(
                UsageSeries(
                    UsageLog.GEMINI,
                    agy,
                    agy.windowFor(WindowKind.FIVE_HOUR, "Gemini")
                        ?: agy.windowFor(WindowKind.FIVE_HOUR).takeIf { !hasCgpt },
                    agy.windowFor(WindowKind.WEEKLY, "Gemini")
                        ?: agy.windowFor(WindowKind.WEEKLY).takeIf { !hasCgpt }
                )
            )
            add(
                UsageSeries(
                    UsageLog.AGY_CGPT,
                    agy,
                    agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT"),
                    agy.windowFor(WindowKind.WEEKLY, "Claude/GPT")
                )
            )
        } else {
            add(
                UsageSeries(
                    UsageLog.GEMINI,
                    agy,
                    agy.windowFor(WindowKind.FIVE_HOUR),
                    agy.windowFor(WindowKind.WEEKLY)
                )
            )
        }
    }

    return candidates.mapNotNull { s ->
        val buckets = log.series[s.label].orEmpty().filter { b ->
            val ms = b.hourEpoch * hourMs
            ms in startMs..nowMs
        }
        val depl5h = log.depletions["${s.label}:5H"].orEmpty().count { it in startMs..nowMs }
        val deplWk = log.depletions["${s.label}:WK"].orEmpty().count { it in startMs..nowMs }
        val total5h = buckets.sumOf { it.used5h }
        val totalWk = buckets.sumOf { it.usedWk }
        val hasLogActivity = total5h > 0.0 || totalWk > 0.0 || depl5h > 0 || deplWk > 0
        val hasStatus = s.quota.status == ProviderStatus.OK || s.quota.status == ProviderStatus.STALE
        val isActive = when (s.label) {
            UsageLog.AGY_CGPT -> s.w5h != null || s.w7d != null || hasLogActivity
            UsageLog.GEMINI -> s.w5h != null || s.w7d != null || (!hasCgpt && hasStatus) || hasLogActivity
            else -> s.w5h != null || s.w7d != null || hasStatus || hasLogActivity
        }
        if (!isActive) return@mapNotNull null

        val w7 = s.w7d
        val paceInfo = w7?.let { QuotaAnalytics.evaluateWindowPace(it, emptyList(), nowMs) }
        val rawDelta = if (w7 != null && paceInfo != null) w7.clampedUsedPercent - paceInfo.elapsedPercent else null
        val paceDeltaPctPoints = rawDelta?.roundToInt()
        val verdict = when {
            w7 == null -> WeeklyPaceVerdict.UNKNOWN
            w7.remainingPercent.roundToInt() <= 0 -> WeeklyPaceVerdict.DEPLETED
            rawDelta == null -> WeeklyPaceVerdict.UNKNOWN
            w7.clampedUsedPercent >= 90.0 || rawDelta >= 10.0 -> WeeklyPaceVerdict.OVER_PACE
            rawDelta <= -10.0 -> WeeklyPaceVerdict.HEADROOM
            else -> WeeklyPaceVerdict.ON_TRACK
        }

        ServiceOverview(
            seriesKey = s.label,
            quota = s.quota,
            w5h = s.w5h,
            w7d = w7,
            paceInfo = paceInfo,
            paceDeltaPctPoints = paceDeltaPctPoints,
            verdict = verdict,
            periodTotal5h = total5h,
            periodTotalWk = totalWk,
            depletions5h = depl5h,
            depletionsWk = deplWk
        )
    }
}

/**
 * Data age to flag as stale: the last refresh failed (STALE), or the data is clearly older than the
 * background refresh would leave it. Returns the time the data was fetched, or null when fresh.
 */
fun ProviderQuota.staleSinceMs(nowMs: Long, refreshIntervalMinutes: Int): Long? {
    if (windows.isEmpty() || updatedAtEpochMs <= 0L) return null
    if (status == ProviderStatus.STALE) return updatedAtEpochMs
    if (status != ProviderStatus.OK) return null
    val maxAge = if (refreshIntervalMinutes > 0) refreshIntervalMinutes * 90_000L + 5 * 60_000L else 60 * 60_000L
    return if (nowMs - updatedAtEpochMs > maxAge) updatedAtEpochMs else null
}

/** Usage of one service in one clock hour. */
@Serializable
data class UsageBucket(
    val hourEpoch: Long,          // epoch hours (epochMs / 3_600_000)
    val used5h: Double = 0.0,     // % of the 5H window consumed in this hour
    val usedWk: Double = 0.0,     // % of the weekly window consumed in this hour
    val activeMin: Double = 0.0   // minutes of active use in this hour
)

@Serializable
data class UsageSample(val epochMs: Long, val used: Double)

/**
 * Long-term usage log (90 days): hourly consumption and active minutes per service, plus the times a
 * window hit 100%. Built incrementally from every refresh; independent of the 7-day sparkline history.
 */
@Serializable
data class UsageLog(
    val series: Map<String, List<UsageBucket>> = emptyMap(),
    val last: Map<String, UsageSample> = emptyMap(),
    val depletions: Map<String, List<Long>> = emptyMap(),
    val firstSampleMs: Long = 0L
) {
    companion object {
        const val GPT = "GPT"
        const val CLAUDE = "CLAUDE"
        const val GEMINI = "GEMINI"
        const val AGY_CGPT = "AGY C/GPT"
        val ALL_SERIES = listOf(GPT, CLAUDE, GEMINI, AGY_CGPT)

        const val RETENTION_MS = 90L * 86_400_000L
        /** A sampled increase never claims more active time than this (sparse background samples). */
        const val MAX_ACTIVE_CREDIT_MS = 15L * 60_000L
        private const val HOUR_MS = 3_600_000L

        /** Folds one snapshot into the log. Pure: returns the new log. */
        fun record(log: UsageLog, snapshot: QuotaSnapshot, nowMs: Long): UsageLog {
            if (snapshot.isDemoData) return log
            val series = log.series.mapValues { it.value.toMutableList() }.toMutableMap()
            val last = log.last.toMutableMap()
            val depletions = log.depletions.mapValues { it.value.toMutableList() }.toMutableMap()
            val hour = nowMs / HOUR_MS

            for (s in usageSeries(snapshot, nowMs)) {
                if (s.quota.status != ProviderStatus.OK) continue
                var d5 = 0.0
                var dWk = 0.0
                var activeMs = 0L
                fun step(kindKey: String, w: QuotaWindow?): Double {
                    w ?: return 0.0
                    val key = "${s.label}:$kindKey"
                    val prev = last[key]
                    val cur = w.clampedUsedPercent
                    last[key] = UsageSample(nowMs, cur)
                    if (prev == null || nowMs <= prev.epochMs) return 0.0
                    if (prev.used < 99.5 && cur >= 99.5) depletions.getOrPut(key) { mutableListOf() }.add(nowMs)
                    val delta = cur - prev.used
                    if (delta <= 0.05) return 0.0 // idle or reset
                    activeMs = max(activeMs, min(nowMs - prev.epochMs, MAX_ACTIVE_CREDIT_MS))
                    return delta
                }
                d5 = step("5H", s.w5h)
                dWk = step("WK", s.w7d)
                if (d5 <= 0.0 && dWk <= 0.0) continue
                val list = series.getOrPut(s.label) { mutableListOf() }
                val idx = list.indexOfLast { it.hourEpoch == hour }
                val activeMin = activeMs / 60_000.0
                if (idx >= 0) {
                    val b = list[idx]
                    list[idx] = b.copy(
                        used5h = b.used5h + d5,
                        usedWk = b.usedWk + dWk,
                        activeMin = min(60.0, b.activeMin + activeMin)
                    )
                } else {
                    list.add(UsageBucket(hour, d5, dWk, min(60.0, activeMin)))
                }
            }

            val cutoffHour = (nowMs - RETENTION_MS) / HOUR_MS
            return UsageLog(
                series = series.mapValues { (_, v) -> v.filter { it.hourEpoch >= cutoffHour } },
                last = last,
                depletions = depletions.mapValues { (_, v) -> v.filter { it >= nowMs - RETENTION_MS } },
                firstSampleMs = if (log.firstSampleMs > 0L) log.firstSampleMs else nowMs
            )
        }
    }
}

/** Everything the analytics screen computes for one service (or all) over a period. */
data class UsageAnalysis(
    val days: Int,
    val coveredDays: Int,
    val total5h: Double,
    val totalWk: Double,
    val activeMinutes: Double,
    val activeDays: Int,
    val ratePerActiveHour: Double?,
    val byHour: DoubleArray,             // 24, chosen metric
    val byWeekday: DoubleArray,          // 7, Mon..Sun, chosen metric
    val heat: Array<DoubleArray>,        // [7][24], chosen metric
    val daily: DoubleArray,              // [days], oldest → today, chosen metric
    val peakHour: Int?,
    val peakWeekday: Int?,               // 0 = Mon
    val depletions5h: Int,
    val depletionsWk: Int,
    val share: List<Pair<String, Double>>, // service → share of active time (0..1)
    val longestStreakMinutes: Double,    // longest run of consecutive active hours, in minutes
    val depletionDayIndices: Set<Int> = emptySet(),
    val recentDepletions: List<DepletionEvent> = emptyList()
) {
    val avgActiveMinutesPerDay: Double get() = if (coveredDays > 0) activeMinutes / coveredDays else 0.0
    val avg5hPerActiveDay: Double get() = if (activeDays > 0) total5h / activeDays else 0.0
    val cycles5h: Double get() = total5h / 100.0
    val avg5hPerCoveredDay: Double get() = if (coveredDays > 0) total5h / coveredDays else 0.0
    val hasData: Boolean get() = activeMinutes > 0.0 || total5h > 0.0
    val hasAnyActivity: Boolean get() = total5h > 0.0 || totalWk > 0.0 || depletions5h > 0 || depletionsWk > 0

    companion object {
        enum class Metric { USAGE, TIME }

        fun compute(
            log: UsageLog,
            series: String?,               // null = all services
            days: Int,
            metric: Metric,
            nowMs: Long,
            zone: ZoneId = ZoneId.systemDefault()
        ): UsageAnalysis {
            val hourMs = 3_600_000L
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val startDate = today.minusDays((days - 1).toLong())
            val startMs = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
            val keys = if (series == null) UsageLog.ALL_SERIES else listOf(series)

            val byHour = DoubleArray(24)
            val byWeekday = DoubleArray(7)
            val heat = Array(7) { DoubleArray(24) }
            val daily = DoubleArray(days)
            var total5h = 0.0
            var totalWk = 0.0
            val activeByHour = HashMap<Long, Double>() // union-ish: per clock hour, capped at 60
            val perService = LinkedHashMap<String, Double>()

            for (key in keys) {
                for (b in log.series[key].orEmpty()) {
                    val ms = b.hourEpoch * hourMs
                    if (ms < startMs || ms > nowMs) continue
                    val t = Instant.ofEpochMilli(ms).atZone(zone)
                    val v = if (metric == Metric.USAGE) b.used5h else b.activeMin
                    val wd = t.dayOfWeek.value - 1
                    byHour[t.hour] += v
                    byWeekday[wd] += v
                    heat[wd][t.hour] += v
                    val dayIdx = (t.toLocalDate().toEpochDay() - startDate.toEpochDay()).toInt()
                    if (dayIdx in 0 until days) daily[dayIdx] += v
                    total5h += b.used5h
                    totalWk += b.usedWk
                    activeByHour[b.hourEpoch] = min(60.0, (activeByHour[b.hourEpoch] ?: 0.0) + b.activeMin)
                    perService[key] = (perService[key] ?: 0.0) + b.activeMin
                }
            }
            if (metric == Metric.TIME && series == null) {
                // Overlapping services in the same hour cannot exceed 60 minutes of wall-clock time.
                for (h in 0 until 24) byHour[h] = 0.0
                for (w in 0 until 7) { byWeekday[w] = 0.0; for (h in 0 until 24) heat[w][h] = 0.0 }
                for (d in 0 until days) daily[d] = 0.0
                for ((he, m) in activeByHour) {
                    val t = Instant.ofEpochMilli(he * hourMs).atZone(zone)
                    val wd = t.dayOfWeek.value - 1
                    byHour[t.hour] += m; byWeekday[wd] += m; heat[wd][t.hour] += m
                    val dayIdx = (t.toLocalDate().toEpochDay() - startDate.toEpochDay()).toInt()
                    if (dayIdx in 0 until days) daily[dayIdx] += m
                }
            }

            val activeMinutes = activeByHour.values.sum()
            val activeDays = activeByHour.keys.map { Instant.ofEpochMilli(it * hourMs).atZone(zone).toLocalDate() }.distinct().size
            val serviceMinutes = perService.values.sum()
            val firstDay = if (log.firstSampleMs > 0L) Instant.ofEpochMilli(log.firstSampleMs).atZone(zone).toLocalDate() else today
            val coveredDays = (today.toEpochDay() - maxOf(firstDay, startDate).toEpochDay() + 1).toInt().coerceIn(1, days)

            var longest = 0.0
            var run = 0.0
            var prevHour = Long.MIN_VALUE
            for (he in activeByHour.keys.sorted()) {
                run = if (he == prevHour + 1) run + activeByHour.getValue(he) else activeByHour.getValue(he)
                longest = max(longest, run)
                prevHour = he
            }

            val depletionEvents = mutableListOf<DepletionEvent>()
            val depletionDayIndices = mutableSetOf<Int>()
            var depletions5h = 0
            var depletionsWk = 0
            for (k in keys) {
                for (ts in log.depletions["$k:5H"].orEmpty()) {
                    if (ts in startMs..nowMs) {
                        depletions5h++
                        depletionEvents.add(DepletionEvent(k, WindowKind.FIVE_HOUR, ts))
                        val dayIdx = (Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toEpochDay() - startDate.toEpochDay()).toInt()
                        if (dayIdx in 0 until days) depletionDayIndices.add(dayIdx)
                    }
                }
                for (ts in log.depletions["$k:WK"].orEmpty()) {
                    if (ts in startMs..nowMs) {
                        depletionsWk++
                        depletionEvents.add(DepletionEvent(k, WindowKind.WEEKLY, ts))
                        val dayIdx = (Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toEpochDay() - startDate.toEpochDay()).toInt()
                        if (dayIdx in 0 until days) depletionDayIndices.add(dayIdx)
                    }
                }
            }

            return UsageAnalysis(
                days = days,
                coveredDays = coveredDays,
                total5h = total5h,
                totalWk = totalWk,
                activeMinutes = activeMinutes,
                activeDays = activeDays,
                ratePerActiveHour = if (series != null && activeMinutes >= 5.0) total5h / (activeMinutes / 60.0) else null,
                byHour = byHour,
                byWeekday = byWeekday,
                heat = heat,
                daily = daily,
                peakHour = byHour.indices.maxByOrNull { byHour[it] }?.takeIf { byHour[it] > 0.0 },
                peakWeekday = byWeekday.indices.maxByOrNull { byWeekday[it] }?.takeIf { byWeekday[it] > 0.0 },
                depletions5h = depletions5h,
                depletionsWk = depletionsWk,
                share = if (serviceMinutes > 0.0) perService.map { (k, v) -> k to v / serviceMinutes }.sortedByDescending { it.second } else emptyList(),
                longestStreakMinutes = longest,
                depletionDayIndices = depletionDayIndices,
                recentDepletions = depletionEvents.sortedByDescending { it.epochMs }
            )
        }
    }
}
