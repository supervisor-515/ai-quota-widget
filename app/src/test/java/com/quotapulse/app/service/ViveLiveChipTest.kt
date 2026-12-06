package com.quotapulse.app.service

import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaAnalytics
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.WindowKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViveLiveChipTest {

    private val now = 1_750_000_000_000L
    private val futureReset = now + 3_600_000L
    private val pastReset = now - 60_000L

    private fun window(
        id: String,
        usedPercent: Double,
        group: String? = null,
        kind: WindowKind = WindowKind.FIVE_HOUR,
        resetsAt: Long? = futureReset
    ) = QuotaWindow(
        id = id,
        label = id,
        group = group,
        kind = kind,
        usedPercent = usedPercent,
        resetsAtEpochMs = resetsAt
    )

    private fun snapshotWith(
        codexWindows: List<QuotaWindow> = emptyList(),
        claudeWindows: List<QuotaWindow> = emptyList(),
        agyWindows: List<QuotaWindow> = emptyList()
    ) = QuotaSnapshot(
        providers = mapOf(
            ProviderId.CODEX to ProviderQuota(ProviderId.CODEX, ProviderStatus.OK, windows = codexWindows),
            ProviderId.CLAUDE to ProviderQuota(ProviderId.CLAUDE, ProviderStatus.OK, windows = claudeWindows),
            ProviderId.ANTIGRAVITY to ProviderQuota(ProviderId.ANTIGRAVITY, ProviderStatus.OK, windows = agyWindows)
        )
    )

    @Test
    fun `picks lowest 5h remaining provider across GPT Claude Gemini`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 15.0)), // 85% remaining
            claudeWindows = listOf(window("cld_5h", usedPercent = 58.0)), // 42% remaining
            agyWindows = listOf(window("gem_5h", usedPercent = 10.0, group = "Gemini")) // 90% remaining
        )

        val chip = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now)
        assertEquals("C 42%", chip)
        assertTrue(chip.length <= ViveCodingService.MAX_SHORT_CRITICAL_TEXT_LEN)
    }

    @Test
    fun `formats GPT and Gemini lowest chips within 6 chars even at 100 percent`() {
        val gptOnly = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 0.0))
        )
        assertEquals("G 100%", ViveCodingService.formatShortCriticalText(gptOnly, DisplayMetricMode.REMAINING, true, now))

        val gemFull = snapshotWith(
            agyWindows = listOf(window("gem_5h", usedPercent = 0.0, group = "Gemini"))
        )
        val gemChip = ViveCodingService.formatShortCriticalText(gemFull, DisplayMetricMode.REMAINING, true, now)
        assertEquals("GM100%", gemChip)
        assertTrue(gemChip.length <= ViveCodingService.MAX_SHORT_CRITICAL_TEXT_LEN)

        val gemPartial = snapshotWith(
            agyWindows = listOf(window("gem_5h", usedPercent = 28.0, group = "Gemini"))
        )
        assertEquals("GM 72%", ViveCodingService.formatShortCriticalText(gemPartial, DisplayMetricMode.REMAINING, true, now))
    }

    @Test
    fun `respects USED display mode while still targeting lowest remaining 5h window`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 15.0)), // 85% remaining
            claudeWindows = listOf(window("cld_5h", usedPercent = 73.0)) // 27% remaining (most urgent)
        )

        val chip = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.USED, true, now)
        assertEquals("C 73%", chip)
    }

    @Test
    fun `applies auto reset before selecting lowest 5h window`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 40.0, resetsAt = futureReset)), // 60% rem
            claudeWindows = listOf(window("cld_5h", usedPercent = 95.0, resetsAt = pastReset)) // auto-reset -> 100% rem
        )

        val chip = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now)
        assertEquals("G 60%", chip)
    }

    @Test
    fun `includes Antigravity Claude-GPT group when split is enabled`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 20.0)), // 80% rem
            agyWindows = listOf(
                window("gem_5h", usedPercent = 10.0, group = "Gemini"), // 90% rem
                window("cgpt_5h", usedPercent = 82.0, group = "Claude/GPT") // 18% rem
            )
        )

        assertEquals(
            "AG 18%",
            ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, splitAntigravity = true, nowEpochMs = now)
        )
        assertEquals(
            "GM 18%",
            ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, splitAntigravity = false, nowEpochMs = now)
        )
    }

    @Test
    fun `falls back to VIVE when no 5h windows exist`() {
        val empty = snapshotWith(
            codexWindows = listOf(window("gpt_wk", usedPercent = 50.0, kind = WindowKind.WEEKLY))
        )
        assertEquals("VIBE", ViveCodingService.formatShortCriticalText(empty, DisplayMetricMode.REMAINING, true, now))
    }

    @Test
    fun `pins Android 16 promoted ongoing extra key`() {
        assertEquals("android.requestPromotedOngoing", ViveCodingService.EXTRA_REQUEST_PROMOTED_ONGOING)
    }

    @Test
    fun `usage forecast wins over lowest percent on the chip`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 80.0, resetsAt = now + 4 * 3_600_000L)), // 20% left, no history
            claudeWindows = listOf(window("cld_5h", usedPercent = 50.0, resetsAt = now + 4 * 3_600_000L))  // 50% left
        )
        val m = 60_000L
        val history = mapOf(
            QuotaAnalytics.historyKey(ProviderId.CLAUDE, "cld_5h") to
                (0..6).map { QuotaHistoryPoint(now - 60 * m + it * 10 * m, 25.0 + it * 25.0 / 6) } // 25%/active hour
        )
        val chip = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now, history)
        assertEquals("C 2H00", chip)
        assertTrue(chip.length <= ViveCodingService.MAX_SHORT_CRITICAL_TEXT_LEN)
    }
}
