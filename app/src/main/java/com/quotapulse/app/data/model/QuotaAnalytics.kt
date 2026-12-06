package com.quotapulse.app.data.model

import kotlin.math.max
import kotlin.math.roundToInt

enum class PaceLevel(val label: String) {
    RELAXED("여유"),
    ON_TRACK("적정"),
    FAST("빠름"),
    CRITICAL("초과 주의")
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

    fun formatBurnEta(): String? {
        val etaMs = estimatedDepletionMs ?: return null
        if (etaMs <= 0L) return null
        val totalMin = max(1L, etaMs / 60_000L)
        val days = totalMin / (60L * 24L)
        val hours = (totalMin % (60L * 24L)) / 60L
        val mins = totalMin % 60L
        val dur = when {
            days > 0L -> "${days}일 ${hours}시간"
            hours > 0L -> if (mins > 0L) "${hours}시간 ${mins}분" else "${hours}시간"
            else -> "${mins}분"
        }
        return "현재 페이스 약 $dur 후 소진 예상"
    }
}

data class ProviderRecommendation(
    val bestLabel: String,
    val bestRemainingPercent: Int,
    val summaryLine: String,
    val soonestResetHint: String? = null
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
    fun usageEtaMs(
        provider: ProviderId,
        w5h: QuotaWindow?,
        w7d: QuotaWindow?,
        history: Map<String, List<QuotaHistoryPoint>>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Long? = listOfNotNull(w5h, w7d)
        .mapNotNull { w -> windowUsageEtaMs(w, history[historyKey(provider, w.id)].orEmpty(), nowEpochMs) }
        .minOrNull()

    fun recommendBestProvider(
        snapshot: QuotaSnapshot,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProviderRecommendation? {
        data class Candidate(
            val label: String,
            val rem5h: Double?,
            val rem7d: Double?,
            val effectiveRem: Double,
            val soonestResetMs: Long?
        )

        val candidates = mutableListOf<Candidate>()

        fun addCandidate(label: String, quota: ProviderQuota, group: String? = null) {
            if (quota.status != ProviderStatus.OK && quota.status != ProviderStatus.STALE) return
            val projected = quota.withAutoResetApplied(nowEpochMs)
            val w5 = projected.windowFor(WindowKind.FIVE_HOUR, group)
            val w7 = projected.windowFor(WindowKind.WEEKLY, group)
            if (w5 == null && w7 == null) return
            val r5 = w5?.remainingPercent
            val r7 = w7?.remainingPercent
            val effective = minOf(r5 ?: 100.0, r7 ?: 100.0)
            val soonest = listOfNotNull(w5?.resetsAtEpochMs, w7?.resetsAtEpochMs)
                .filter { it > nowEpochMs }
                .minOrNull()
            candidates.add(Candidate(label, r5, r7, effective, soonest))
        }

        addCandidate("Codex", snapshot[ProviderId.CODEX])
        addCandidate("Claude", snapshot[ProviderId.CLAUDE])
        val agy = snapshot[ProviderId.ANTIGRAVITY]
        if (agy.windowFor(WindowKind.FIVE_HOUR, "Gemini") != null || agy.windowFor(WindowKind.WEEKLY, "Gemini") != null) {
            addCandidate("Gemini", agy, "Gemini")
        }
        if (agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT") != null || agy.windowFor(WindowKind.WEEKLY, "Claude/GPT") != null) {
            addCandidate("AGY C/GPT", agy, "Claude/GPT")
        }

        if (candidates.isEmpty()) return null

        val sorted = candidates.sortedByDescending { it.effectiveRem }
        val best = sorted.first()
        val strained = sorted.filter { it.effectiveRem <= 25.0 }

        val topOthers = sorted.drop(1).take(2).joinToString(" · ") {
            "${it.label} ${it.effectiveRem.roundToInt()}%"
        }
        val summary = when {
            best.effectiveRem <= 10.0 -> "모든 서비스 한도가 거의 소진되었습니다"
            strained.isNotEmpty() -> {
                val strainedName = strained.last().label
                "$strainedName 여유 부족 · 지금 가장 여유: ${best.label} (${best.effectiveRem.roundToInt()}%)"
            }
            topOthers.isNotBlank() -> "가장 여유: ${best.label} ${best.effectiveRem.roundToInt()}%  ($topOthers)"
            else -> "가장 여유: ${best.label} ${best.effectiveRem.roundToInt()}%"
        }

        // Find soonest reset among windows with noticeable usage (>= 20%)
        val soonestReset = listOf(
            "Codex" to snapshot[ProviderId.CODEX],
            "Claude" to snapshot[ProviderId.CLAUDE],
            "Antigravity" to snapshot[ProviderId.ANTIGRAVITY]
        ).flatMap { (name, q) ->
            if (q.status != ProviderStatus.OK && q.status != ProviderStatus.STALE) emptyList()
            else q.withAutoResetApplied(nowEpochMs).windows
                .filter { it.clampedUsedPercent >= 20.0 && (it.resetsAtEpochMs ?: 0L) > nowEpochMs }
                .map { w -> Triple("$name ${w.label}", w.resetsAtEpochMs!!, w.resetsAtEpochMs - nowEpochMs) }
        }.minByOrNull { it.third }

        val resetHint = soonestReset?.let { (label, resetMs, _) ->
            "가장 빠른 리셋: $label (${TimeFormatter.formatCountdown(resetMs, nowEpochMs = nowEpochMs)})"
        }

        return ProviderRecommendation(
            bestLabel = best.label,
            bestRemainingPercent = best.effectiveRem.roundToInt(),
            summaryLine = summary,
            soonestResetHint = resetHint
        )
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
