package com.quotapulse.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaAnalyticsTest {

    @Test
    fun evaluateWindowPace_detectsFastBurnAndDepletionEta() {
        val now = 1_700_000_000_000L
        // 5-hour window, 2 hours elapsed (40%), 3 hours left; 60% used -> delta = +20% (FAST)
        val resetsAt = now + 3L * 3600_000L
        val window = QuotaWindow(
            id = "claude_5h",
            label = "5시간",
            kind = WindowKind.FIVE_HOUR,
            usedPercent = 60.0,
            resetsAtEpochMs = resetsAt
        )
        // 1 hour ago used was 20%, now 60% -> 40%/hr burn rate -> 40% left => ~1h ETA (< 3h reset)
        val history = listOf(
            QuotaHistoryPoint(now - 60L * 60_000L, 20.0),
            QuotaHistoryPoint(now - 30L * 60_000L, 40.0)
        )

        val pace = QuotaAnalytics.evaluateWindowPace(window, history, now)
        assertNotNull(pace)
        assertEquals(40.0, pace!!.elapsedPercent, 0.5)
        assertEquals(PaceLevel.FAST, pace.paceLevel)
        assertNotNull(pace.estimatedDepletionMs)
        assertTrue(pace.estimatedDepletionMs!! in (50L * 60_000L)..(70L * 60_000L))
    }

    @Test
    fun recommendBestProvider_picksHighestRemainingAndSoonestReset() {
        val now = 1_700_000_000_000L
        val snapshot = QuotaSnapshot(
            providers = mapOf(
                ProviderId.CODEX to ProviderQuota(
                    provider = ProviderId.CODEX,
                    status = ProviderStatus.OK,
                    windows = listOf(
                        QuotaWindow("codex_5h", "5시간", kind = WindowKind.FIVE_HOUR, usedPercent = 20.0, resetsAtEpochMs = now + 3L * 3600_000L)
                    )
                ),
                ProviderId.CLAUDE to ProviderQuota(
                    provider = ProviderId.CLAUDE,
                    status = ProviderStatus.OK,
                    windows = listOf(
                        QuotaWindow("claude_5h", "5시간", kind = WindowKind.FIVE_HOUR, usedPercent = 90.0, resetsAtEpochMs = now + 45L * 60_000L)
                    )
                ),
                ProviderId.ANTIGRAVITY to ProviderQuota(
                    provider = ProviderId.ANTIGRAVITY,
                    status = ProviderStatus.OK,
                    windows = listOf(
                        QuotaWindow("gem_5h", "Gemini 5h", group = "Gemini", kind = WindowKind.FIVE_HOUR, usedPercent = 10.0, resetsAtEpochMs = now + 4L * 3600_000L)
                    )
                )
            )
        )

        val rec = QuotaAnalytics.recommendBestProvider(snapshot, nowEpochMs = now)
        assertNotNull(rec)
        assertEquals("GEMINI", rec!!.bestLabel)
        assertEquals(90, rec.bestRemainingPercent)
        assertEquals(null, rec.eta)
    }

    @Test
    fun recommendBestProvider_prefersServiceThatLastsUntilReset() {
        val now = 1_700_000_000_000L
        val hist = mapOf(QuotaAnalytics.historyKey(ProviderId.CLAUDE, "c5") to twoSessions(now))
        // Claude has more left (70%) but at 20%/h runs out in 3H30, before its 4H reset.
        // GPT has less (40%) but no burn history, so it lasts until reset.
        val snapshot = QuotaSnapshot(
            providers = mapOf(
                ProviderId.CODEX to ProviderQuota(
                    ProviderId.CODEX, status = ProviderStatus.OK,
                    windows = listOf(QuotaWindow("g5", "5H", kind = WindowKind.FIVE_HOUR, usedPercent = 60.0, resetsAtEpochMs = now + 4 * 60 * min))
                ),
                ProviderId.CLAUDE to ProviderQuota(
                    ProviderId.CLAUDE, status = ProviderStatus.OK,
                    windows = listOf(QuotaWindow("c5", "5H", kind = WindowKind.FIVE_HOUR, usedPercent = 30.0, resetsAtEpochMs = now + 4 * 60 * min))
                )
            )
        )
        val rec = QuotaAnalytics.recommendBestProvider(snapshot, hist, now)
        assertEquals("GPT", rec!!.bestLabel)
    }

    @Test
    fun isWithinQuietHours_handlesOvernightAndDaytimeRanges() {
        // Overnight 23:00 .. 08:00
        assertTrue(QuotaAnalytics.isWithinQuietHours(23, 23, 8))
        assertTrue(QuotaAnalytics.isWithinQuietHours(2, 23, 8))
        assertTrue(QuotaAnalytics.isWithinQuietHours(7, 23, 8))
        assertFalse(QuotaAnalytics.isWithinQuietHours(8, 23, 8))
        assertFalse(QuotaAnalytics.isWithinQuietHours(14, 23, 8))

        // Daytime 13:00 .. 15:00
        assertTrue(QuotaAnalytics.isWithinQuietHours(13, 13, 15))
        assertTrue(QuotaAnalytics.isWithinQuietHours(14, 13, 15))
        assertFalse(QuotaAnalytics.isWithinQuietHours(15, 13, 15))
        assertFalse(QuotaAnalytics.isWithinQuietHours(12, 13, 15))
    }

    private val min = 60_000L

    /** Two 30-minute sessions (+10% each) separated by 3 hours of idle time. */
    private fun twoSessions(now: Long): List<QuotaHistoryPoint> {
        val pts = mutableListOf<QuotaHistoryPoint>()
        val s1 = now - 4 * 60 * min
        for (i in 0..6) pts.add(QuotaHistoryPoint(s1 + i * 5 * min, 10.0 + i * 10.0 / 6))
        for (k in 1..36) pts.add(QuotaHistoryPoint(s1 + 30 * min + k * 5 * min, 20.0)) // idle, flat
        val s2 = now - 30 * min
        for (i in 1..6) pts.add(QuotaHistoryPoint(s2 + i * 5 * min, 20.0 + i * 10.0 / 6))
        return pts
    }

    @Test
    fun activeBurnRate_ignoresIdleTime() {
        val now = 1_700_000_000_000L
        val rate = QuotaAnalytics.activeBurnRatePerHour(twoSessions(now), now, 24 * 60 * min)
        assertNotNull(rate)
        assertEquals(20.0, rate!!, 0.5) // 20% over 1 active hour, not 20% over 4 wall-clock hours
    }

    @Test
    fun activeBurnRate_skipsResetDrop() {
        val now = 1_700_000_000_000L
        val pts = listOf(
            QuotaHistoryPoint(now - 60 * min, 80.0),
            QuotaHistoryPoint(now - 30 * min, 90.0),
            QuotaHistoryPoint(now - 25 * min, 0.0), // reset
            QuotaHistoryPoint(now - 20 * min, 3.0),
            QuotaHistoryPoint(now, 9.0)
        )
        val rate = QuotaAnalytics.activeBurnRatePerHour(pts, now, 24 * 60 * min)
        assertNotNull(rate)
        assertEquals((10.0 + 9.0) / (55.0 / 60.0), rate!!, 0.5) // 30 + 25 active minutes
    }

    @Test
    fun activeBurnRate_needsEnoughUsage() {
        val now = 1_700_000_000_000L
        val pts = listOf(QuotaHistoryPoint(now - 10 * min, 5.0), QuotaHistoryPoint(now, 6.0))
        assertEquals(null, QuotaAnalytics.activeBurnRatePerHour(pts, now, 24 * 60 * min))
    }

    @Test
    fun usageEta_onlyWhenItRunsOutBeforeReset() {
        val now = 1_700_000_000_000L
        val hist = mapOf(QuotaAnalytics.historyKey(ProviderId.CLAUDE, "c5") to twoSessions(now))
        // 30% used -> 70% left at 20%/active hour = 3H30 of use
        val w = QuotaWindow("c5", "5H", kind = WindowKind.FIVE_HOUR, usedPercent = 30.0, resetsAtEpochMs = now + 4 * 60 * min)
        assertEquals(210.0, QuotaAnalytics.usageEtaMs(ProviderId.CLAUDE, w, null, hist, now)!! / min.toDouble(), 3.0)
        val soonReset = w.copy(resetsAtEpochMs = now + 2 * 60 * min)
        assertEquals(null, QuotaAnalytics.usageEtaMs(ProviderId.CLAUDE, soonReset, null, hist, now))
    }

    @Test
    fun usageEta_takesWeeklyWhenItIsTheBindingLimit() {
        val now = 1_700_000_000_000L
        val hist = mapOf(
            QuotaAnalytics.historyKey(ProviderId.CLAUDE, "c5") to twoSessions(now),
            QuotaAnalytics.historyKey(ProviderId.CLAUDE, "c7") to twoSessions(now).map { it.copy(usedPercent = it.usedPercent / 2) }
        )
        val w5 = QuotaWindow("c5", "5H", kind = WindowKind.FIVE_HOUR, usedPercent = 10.0, resetsAtEpochMs = now + 3 * 60 * min)
        val w7 = QuotaWindow("c7", "WK", kind = WindowKind.WEEKLY, usedPercent = 95.0, resetsAtEpochMs = now + 3 * 24 * 60 * min)
        // 5H would not run out before its reset; weekly: 5% left at 10%/h = 30 min
        assertEquals(30.0, QuotaAnalytics.usageEtaMs(ProviderId.CLAUDE, w5, w7, hist, now)!! / min.toDouble(), 2.0)
    }

    @Test
    fun formatUsageEta_namesTheWindow() {
        assertEquals("1H20 쓰면 5H 소진", TimeFormatter.formatUsageEta(UsageEta(80 * min, WindowKind.FIVE_HOUR)))
        assertEquals("1D06 쓰면 WK 소진", TimeFormatter.formatUsageEta(UsageEta(30 * 60 * min, WindowKind.WEEKLY)))
    }

    @Test
    fun usageLog_recordsHourlyUsageAndDepletion() {
        val zone = java.time.ZoneOffset.UTC
        val base = 1_700_000_000_000L / 3_600_000L * 3_600_000L // hour boundary
        fun snap(used: Double) = QuotaSnapshot(
            providers = mapOf(
                ProviderId.CLAUDE to ProviderQuota(
                    ProviderId.CLAUDE, status = ProviderStatus.OK,
                    windows = listOf(QuotaWindow("c5", "5H", kind = WindowKind.FIVE_HOUR, usedPercent = used, resetsAtEpochMs = base + 5 * 60 * min))
                )
            )
        )
        var log = UsageLog()
        log = UsageLog.record(log, snap(10.0), base)
        log = UsageLog.record(log, snap(20.0), base + 5 * min)   // +10%, 5 min active
        log = UsageLog.record(log, snap(20.0), base + 10 * min)  // idle
        log = UsageLog.record(log, snap(100.0), base + 40 * min) // +80%, capped 15 min active, depleted
        val buckets = log.series[UsageLog.CLAUDE]!!
        assertEquals(1, buckets.size)
        assertEquals(90.0, buckets[0].used5h, 0.01)
        assertEquals(20.0, buckets[0].activeMin, 0.01)
        assertEquals(1, log.depletions["CLAUDE:5H"]!!.size)

        val a = UsageAnalysis.compute(log, null, 7, UsageAnalysis.Companion.Metric.TIME, base + 50 * min, zone)
        assertTrue(a.hasData)
        assertEquals(20.0, a.activeMinutes, 0.01)
        assertEquals(1, a.depletions5h)
        val hour = java.time.Instant.ofEpochMilli(base).atZone(zone).hour
        assertEquals(hour, a.peakHour)
    }

    @Test
    fun formatUsageEtaShort_isCompact() {
        assertEquals("1H20 소진", TimeFormatter.formatUsageEtaShort(80 * min))
    }

    @Test
    fun computeServiceOverviews_excludesUnconfiguredAndComputesWeeklyVerdicts() {
        val zone = java.time.ZoneOffset.UTC
        val dayMs = 86_400_000L
        val now = 1_700_000_000_000L
        val weekMs = 7L * dayMs
        val hourEpoch = now / 3_600_000L

        // 50% of weekly elapsed (3.5 days left)
        val halfWeekReset = now + weekMs / 2
        val snapshot = QuotaSnapshot(
            providers = mapOf(
                ProviderId.CODEX to ProviderQuota(
                    provider = ProviderId.CODEX,
                    status = ProviderStatus.OK,
                    windows = listOf(
                        QuotaWindow("g5", "5H", kind = WindowKind.FIVE_HOUR, usedPercent = 20.0, resetsAtEpochMs = now + 2 * 3_600_000L),
                        // 25% used vs 50% elapsed -> -25%p HEADROOM
                        QuotaWindow("g7", "WK", kind = WindowKind.WEEKLY, usedPercent = 25.0, resetsAtEpochMs = halfWeekReset)
                    )
                ),
                ProviderId.CLAUDE to ProviderQuota(
                    provider = ProviderId.CLAUDE,
                    status = ProviderStatus.OK,
                    windows = listOf(
                        QuotaWindow("c5", "5H", kind = WindowKind.FIVE_HOUR, usedPercent = 40.0, resetsAtEpochMs = now + 2 * 3_600_000L),
                        // 66% used vs 50% elapsed -> +16%p OVER_PACE
                        QuotaWindow("c7", "WK", kind = WindowKind.WEEKLY, usedPercent = 66.0, resetsAtEpochMs = halfWeekReset)
                    )
                ),
                ProviderId.ANTIGRAVITY to ProviderQuota(
                    provider = ProviderId.ANTIGRAVITY,
                    status = ProviderStatus.NOT_CONFIGURED
                )
            )
        )

        val log = UsageLog(
            series = mapOf(
                UsageLog.GPT to listOf(UsageBucket(hourEpoch - 1, used5h = 120.0, usedWk = 15.0, activeMin = 30.0)),
                UsageLog.CLAUDE to listOf(UsageBucket(hourEpoch - 1, used5h = 340.0, usedWk = 40.0, activeMin = 45.0))
            ),
            depletions = mapOf(
                "${UsageLog.CLAUDE}:5H" to listOf(now - 2 * 3_600_000L, now - dayMs)
            ),
            firstSampleMs = now - 5 * dayMs
        )

        val overviews = computeServiceOverviews(snapshot, log, splitAntigravity = true, days = 7, nowMs = now, zone = zone)
        // AGY is NOT_CONFIGURED and has no log data -> excluded (both GEMINI & AGY C/GPT excluded)
        assertEquals(listOf(UsageLog.GPT, UsageLog.CLAUDE), overviews.map { it.seriesKey })

        val gptOv = overviews[0]
        assertEquals(WeeklyPaceVerdict.HEADROOM, gptOv.verdict)
        assertEquals(-25, gptOv.paceDeltaPctPoints)
        assertEquals(1.2, gptOv.cycles5h, 0.01)
        assertEquals(0, gptOv.totalDepletions)

        val claudeOv = overviews[1]
        assertEquals(WeeklyPaceVerdict.OVER_PACE, claudeOv.verdict)
        assertEquals(16, claudeOv.paceDeltaPctPoints)
        assertEquals(3.4, claudeOv.cycles5h, 0.01)
        assertEquals(2, claudeOv.totalDepletions)
        assertTrue(claudeOv.isAlert)

        // When weekly hits 0% remaining (100% used), verdict is DEPLETED and splitAntigravity=false hides AGY C/GPT
        val depletedSnap = snapshot.copy(
            providers = snapshot.providers + (
                ProviderId.ANTIGRAVITY to ProviderQuota(
                    provider = ProviderId.ANTIGRAVITY,
                    status = ProviderStatus.OK,
                    windows = listOf(
                        QuotaWindow("gem_5h", "5H", group = "Gemini", kind = WindowKind.FIVE_HOUR, usedPercent = 10.0, resetsAtEpochMs = now + 3_600_000L),
                        QuotaWindow("gem_wk", "WK", group = "Gemini", kind = WindowKind.WEEKLY, usedPercent = 100.0, resetsAtEpochMs = halfWeekReset),
                        QuotaWindow("cgpt_5h", "5H", group = "Claude/GPT", kind = WindowKind.FIVE_HOUR, usedPercent = 50.0, resetsAtEpochMs = now + 3_600_000L),
                        QuotaWindow("cgpt_wk", "WK", group = "Claude/GPT", kind = WindowKind.WEEKLY, usedPercent = 52.0, resetsAtEpochMs = halfWeekReset)
                    )
                )
            )
        )
        val splitOff = computeServiceOverviews(depletedSnap, log, splitAntigravity = false, days = 7, nowMs = now, zone = zone)
        assertEquals(listOf(UsageLog.GPT, UsageLog.CLAUDE, UsageLog.GEMINI), splitOff.map { it.seriesKey })
        assertEquals(WeeklyPaceVerdict.DEPLETED, splitOff.last().verdict)

        val splitOn = computeServiceOverviews(depletedSnap, log, splitAntigravity = true, days = 7, nowMs = now, zone = zone)
        assertEquals(listOf(UsageLog.GPT, UsageLog.CLAUDE, UsageLog.GEMINI, UsageLog.AGY_CGPT), splitOn.map { it.seriesKey })
        assertEquals(WeeklyPaceVerdict.DEPLETED, splitOn[2].verdict)
        assertEquals(WeeklyPaceVerdict.ON_TRACK, splitOn[3].verdict)
    }

    @Test
    fun usageAnalysis_singleServiceIsolatesCyclesAndDepletionEventsNewestFirst() {
        val zone = java.time.ZoneOffset.UTC
        val dayMs = 86_400_000L
        val hourMs = 3_600_000L
        // Anchor at 12:00 UTC so -2 days and today are cleanly separated
        val now = (1_700_000_000_000L / dayMs) * dayMs + 12 * hourMs
        val nowHour = now / hourMs

        val olderDepl = now - 3 * dayMs + 2 * hourMs
        val newerDepl = now - 2 * hourMs
        val outsideRangeDepl = now - 10 * dayMs
        val gptDepl = now - 1 * hourMs

        val log = UsageLog(
            series = mapOf(
                UsageLog.CLAUDE to listOf(
                    UsageBucket(nowHour - 49, used5h = 100.0, usedWk = 15.0, activeMin = 30.0),
                    UsageBucket(nowHour - 1, used5h = 250.0, usedWk = 30.0, activeMin = 50.0)
                ),
                UsageLog.GPT to listOf(
                    UsageBucket(nowHour - 1, used5h = 999.0, usedWk = 80.0, activeMin = 60.0)
                )
            ),
            depletions = mapOf(
                "${UsageLog.CLAUDE}:5H" to listOf(outsideRangeDepl, olderDepl),
                "${UsageLog.CLAUDE}:WK" to listOf(newerDepl),
                "${UsageLog.GPT}:5H" to listOf(gptDepl)
            ),
            firstSampleMs = now - 4 * dayMs // 5 covered days (day -4..today)
        )

        val a = UsageAnalysis.compute(log, UsageLog.CLAUDE, days = 7, metric = UsageAnalysis.Companion.Metric.USAGE, nowMs = now, zone = zone)
        assertEquals(5, a.coveredDays)
        assertEquals(350.0, a.total5h, 0.01) // ignores GPT's 999%
        assertEquals(3.5, a.cycles5h, 0.01)
        assertEquals(70.0, a.avg5hPerCoveredDay, 0.01) // 350 / 5 covered days
        assertEquals(1, a.depletions5h)
        assertEquals(1, a.depletionsWk)
        assertEquals(setOf(3, 6), a.depletionDayIndices) // -3D = idx 3, today = idx 6
        assertEquals(2, a.recentDepletions.size)
        assertEquals(DepletionEvent(UsageLog.CLAUDE, WindowKind.WEEKLY, newerDepl), a.recentDepletions[0])
        assertEquals(DepletionEvent(UsageLog.CLAUDE, WindowKind.FIVE_HOUR, olderDepl), a.recentDepletions[1])
    }
}
