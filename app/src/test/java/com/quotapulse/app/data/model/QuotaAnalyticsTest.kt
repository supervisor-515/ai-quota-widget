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
        assertTrue(pace.formatBurnEta()!!.contains("소진 예상"))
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

        val rec = QuotaAnalytics.recommendBestProvider(snapshot, now)
        assertNotNull(rec)
        assertEquals("Gemini", rec!!.bestLabel)
        assertEquals(90, rec.bestRemainingPercent)
        assertTrue(rec.summaryLine.contains("Claude"))
        assertTrue(rec.summaryLine.contains("Gemini"))
        assertTrue(rec.soonestResetHint!!.contains("Claude"))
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
}
