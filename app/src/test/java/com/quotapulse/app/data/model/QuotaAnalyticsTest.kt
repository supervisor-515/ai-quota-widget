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
}
