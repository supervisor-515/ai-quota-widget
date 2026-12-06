package com.quotapulse.app.data.model

import kotlin.math.max
import kotlin.math.roundToInt

enum class PaceLevel {
    RELAXED,
    ON_TRACK,
    FAST,
    CRITICAL
}

data class WindowPaceInfo(
    val elapsedPercent: Double,
    val paceLevel: PaceLevel,
    val burnRatePerHour: Double? = null,
    val estimatedDepletionMs: Long? = null
) {
    fun markerFraction(mode: DisplayMetricMode): Float {
        val elapsedFrac = (elapsedPercent / 100.0).toFloat().coerceIn(0f, 1f)
        return when (mode) {
            DisplayMetricMode.USED -> elapsedFrac
            DisplayMetricMode.REMAINING -> (1f - elapsedFrac).coerceIn(0f, 1f)
        }
    }
}

/** Usage-time depletion forecast: [ms] of active use until the [kind] window runs out. */
data class UsageEta(val ms: Long, val kind: WindowKind)

/**
 * Service that lasts longest if used now. [etaMs] is null when none of its windows would run out
 * before resetting at the current usage pace (then [remainingPercent] decides).
 */
data class ProviderRecommendation(
    val bestLabel: String,
    val bestRemainingPercent: Int,
    val eta: UsageEta? = null
)

/**
 * Pure analytics helpers for QuotaPulse:
 * - Elapsed time ratio & pace classification on 5h / 7d windows
 * - Burn-rate and depletion ETA from local usage history
 * - Best-available AI recommendation banner
 * - Quiet hours schedule evaluation
 */
object QuotaAnalytics {

    const val FIVE_HOUR_MS = 5L * 3600_000L
    const val WEEKLY_MS = 7L * 86400_000L

    fun historyKey(provider: ProviderId, windowId: String): String =
        "${provider.name}:$windowId"

    fun windowDurationMs(kind: WindowKind): Long? = when (kind) {
        WindowKind.FIVE_HOUR -> FIVE_HOUR_MS
        WindowKind.WEEKLY -> WEEKLY_MS
        WindowKind.OTHER -> null
    }

    fun evaluateWindowPace(
        window: QuotaWindow,
        history: List<QuotaHistoryPoint> = emptyList(),
        nowEpochMs: Long = System.currentTimeMillis()
    ): WindowPaceInfo? {
        val durationMs = windowDurationMs(window.kind) ?: return null
        val resetsAt = window.resetsAtEpochMs ?: return null
        val remainingToReset = resetsAt - nowEpochMs
        if (remainingToReset <= 0L || remainingToReset > durationMs + 30 * 60_000L) {
            return null
        }

        val elapsedMs = (durationMs - remainingToReset).coerceIn(0L, durationMs)
        val elapsedPct = (elapsedMs.toDouble() / durationMs.toDouble()) * 100.0
        val used = window.clampedUsedPercent
        val delta = used - elapsedPct

        val pace = when {
            used >= 90.0 || delta >= 25.0 -> PaceLevel.CRITICAL
            delta >= 10.0 -> PaceLevel.FAST
            delta <= -12.0 -> PaceLevel.RELAXED
            else -> PaceLevel.ON_TRACK
        }

        val burnRate = computeBurnRatePerHour(
            window = window,
            history = history,
            windowStartEpochMs = resetsAt - durationMs,
            nowEpochMs = nowEpochMs
        )
        val remainingQuota = window.remainingPercent
        val etaMs = if (burnRate != null && burnRate >= 0.5 && remainingQuota > 0.5) {
            val hoursLeft = remainingQuota / burnRate
            val rawMs = (hoursLeft * 3600_000.0).toLong()
            // Only show depletion ETA if it would actually run out before the window resets
            if (rawMs in 60_000L until remainingToReset) rawMs else null
        } else {
            null
        }

        return WindowPaceInfo(
            elapsedPercent = elapsedPct.coerceIn(0.0, 100.0),
            paceLevel = pace,
            burnRatePerHour = burnRate,
            estimatedDepletionMs = etaMs
        )
    }

    fun computeBurnRatePerHour(
        window: QuotaWindow,
        history: List<QuotaHistoryPoint>,
        windowStartEpochMs: Long,
        nowEpochMs: Long
    ): Double? {
        val cyclePoints = history
            .filter { it.epochMs >= windowStartEpochMs && it.epochMs <= nowEpochMs }
            .sortedBy { it.epochMs }
        if (cyclePoints.isEmpty()) return null

        // Look back up to 2 hours for 5h windows, or 24 hours for weekly windows
        val lookbackMs = if (window.kind == WindowKind.FIVE_HOUR) 2L * 3600_000L else 24L * 3600_000L
        val recent = cyclePoints.filter { it.epochMs >= nowEpochMs - lookbackMs }
        val base = recent.firstOrNull() ?: cyclePoints.first()

        // Find monotonic segment from the last reset drop
        val latestUsed = window.clampedUsedPercent
        val elapsedMs = nowEpochMs - base.epochMs
        if (elapsedMs < 3L * 60_000L) return null // Need at least 3 minutes span

        val deltaUsed = latestUsed - base.usedPercent
        if (deltaUsed <= 0.5) return null

        val elapsedHours = elapsedMs.toDouble() / 3600_000.0
        return deltaUsed / elapsedHours
    }

    /** Idle gap that splits two usage sessions: no increase for this long means the user stopped. */
    const val SESSION_GAP_MS = 20L * 60_000L
    /** Upper bound on how much active time a single sampled increase can claim (sparse background samples). */
    const val MAX_STEP_CREDIT_MS = 30L * 60_000L
    const val MIN_ACTIVE_MS = 5L * 60_000L
    const val MIN_ACTIVE_USED = 2.0

    /**
     * Usage-time based burn rate: percent consumed per hour of *active* use.
     * Wall-clock idle time (nights, breaks) is excluded by grouping increases into sessions;
     * reset drops are skipped, so history across several cycles is used.
     */
    fun activeBurnRatePerHour(
        history: List<QuotaHistoryPoint>,
        nowEpochMs: Long,
        lookbackMs: Long
    ): Double? {
        val pts = history
            .filter { it.epochMs in (nowEpochMs - lookbackMs)..nowEpochMs }
            .sortedBy { it.epochMs }
        if (pts.size < 2) return null
        var activeMs = 0L
        var used = 0.0
        var sessionStart = -1L
        var sessionEnd = -1L
        fun close() {
            if (sessionStart >= 0L) activeMs += sessionEnd - sessionStart
            sessionStart = -1L
            sessionEnd = -1L
        }
        for (i in 1 until pts.size) {
            val prev = pts[i - 1]
            val cur = pts[i]
            val delta = cur.usedPercent - prev.usedPercent
            when {
                delta < -0.5 -> close() // window reset
                delta > 0.05 -> {
                    val segStart = maxOf(prev.epochMs, cur.epochMs - MAX_STEP_CREDIT_MS)
                    if (sessionStart >= 0L && segStart - sessionEnd <= SESSION_GAP_MS) {
                        sessionEnd = cur.epochMs
                    } else {
                        close()
                        sessionStart = segStart
                        sessionEnd = cur.epochMs
                    }
                    used += delta
                }
            }
        }
        close()
        if (activeMs < MIN_ACTIVE_MS || used < MIN_ACTIVE_USED) return null
        return used / (activeMs.toDouble() / 3600_000.0)
    }

    /**
     * Active-use time left on one window before it runs out, or null when it would not run out
     * before its reset (or there is not enough usage history yet).
     */
    fun windowUsageEtaMs(
        window: QuotaWindow,
        history: List<QuotaHistoryPoint>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Long? {
        val lookback = if (window.kind == WindowKind.WEEKLY) WEEKLY_MS else 2L * 86400_000L
        val rate = activeBurnRatePerHour(history, nowEpochMs, lookback) ?: return null
        val remaining = window.remainingPercent
        if (remaining <= 0.0) return 0L
        val etaMs = (remaining / rate * 3600_000.0).toLong().coerceAtLeast(60_000L)
        val resetIn = window.resetsAtEpochMs?.let { it - nowEpochMs }
        return if (resetIn != null && resetIn > 0L && etaMs >= resetIn) null else etaMs
    }

    /**
     * Usage-time based depletion forecast for one service: the active-use time until the first of its
     * 5H / weekly windows runs out. Null when neither would run out before resetting.
     */
    fun usageEta(
        provider: ProviderId,
        w5h: QuotaWindow?,
        w7d: QuotaWindow?,
        history: Map<String, List<QuotaHistoryPoint>>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): UsageEta? = listOfNotNull(w5h, w7d)
        .mapNotNull { w ->
            windowUsageEtaMs(w, history[historyKey(provider, w.id)].orEmpty(), nowEpochMs)?.let { UsageEta(it, w.kind) }
        }
        .minByOrNull { it.ms }

    fun usageEtaMs(
        provider: ProviderId,
        w5h: QuotaWindow?,
        w7d: QuotaWindow?,
        history: Map<String, List<QuotaHistoryPoint>>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Long? = usageEta(provider, w5h, w7d, history, nowEpochMs)?.ms

    /** Current active-use pace for a window (% per active hour), or null without enough history. */
    fun windowActiveRate(
        provider: ProviderId,
        window: QuotaWindow,
        history: Map<String, List<QuotaHistoryPoint>>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Double? {
        val lookback = if (window.kind == WindowKind.WEEKLY) WEEKLY_MS else 2L * 86400_000L
        return activeBurnRatePerHour(history[historyKey(provider, window.id)].orEmpty(), nowEpochMs, lookback)
    }

    /**
     * Picks the service that lasts longest if used from now on: services that would not run out before
     * their reset come first (ranked by remaining %), then the rest by usage-time ETA.
     */
    fun recommendBestProvider(
        snapshot: QuotaSnapshot,
        history: Map<String, List<QuotaHistoryPoint>> = emptyMap(),
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProviderRecommendation? {
        data class Candidate(val label: String, val remaining: Double, val eta: UsageEta?)

        val candidates = usageSeries(snapshot, nowEpochMs).mapNotNull { s ->
            if (s.quota.status != ProviderStatus.OK && s.quota.status != ProviderStatus.STALE) return@mapNotNull null
            if (s.w5h == null && s.w7d == null) return@mapNotNull null
            val remaining = minOf(s.w5h?.remainingPercent ?: 100.0, s.w7d?.remainingPercent ?: 100.0)
            Candidate(s.label, remaining, usageEta(s.quota.provider, s.w5h, s.w7d, history, nowEpochMs))
        }
        val best = candidates.maxWithOrNull(
            compareBy<Candidate>({ it.eta == null && it.remaining > 0.5 }, { it.eta?.ms ?: 0L }, { it.remaining })
        ) ?: return null
        return ProviderRecommendation(best.label, best.remaining.roundToInt(), best.eta)
    }

    /**
     * Checks whether [currentHour] (0..23) falls inside [startHour, endHour).
     * Handles overnight ranges like 23..8 as well as daytime ranges like 13..15.
     */
    fun isWithinQuietHours(currentHour: Int, startHour: Int, endHour: Int): Boolean {
        val h = currentHour.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        if (s == e) return false
        return if (s < e) {
            h in s until e
        } else {
            h >= s || h < e
        }
    }
}
