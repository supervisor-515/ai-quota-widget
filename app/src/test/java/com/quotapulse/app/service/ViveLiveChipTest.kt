package com.quotapulse.app.service

import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.WindowKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        agyWindows: List<QuotaWindow> = emptyList(),
        codexStatus: ProviderStatus = ProviderStatus.OK,
        claudeStatus: ProviderStatus = ProviderStatus.OK,
        agyStatus: ProviderStatus = ProviderStatus.OK
    ) = QuotaSnapshot(
        providers = mapOf(
            ProviderId.CODEX to ProviderQuota(ProviderId.CODEX, codexStatus, windows = codexWindows),
            ProviderId.CLAUDE to ProviderQuota(ProviderId.CLAUDE, claudeStatus, windows = claudeWindows),
            ProviderId.ANTIGRAVITY to ProviderQuota(ProviderId.ANTIGRAVITY, agyStatus, windows = agyWindows)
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
        val title = ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, true, "VIBE 1:32", now)
        assertEquals("C 42%", chip)
        assertEquals("CLAUDE 42%", title)
        assertFalse(title.contains("↻"))
        assertTrue(chip.length <= ViveCodingService.MAX_SHORT_CRITICAL_TEXT_LEN)
    }

    @Test
    fun `formats GPT and Gemini lowest chips within 6 chars even at 100 percent`() {
        val gptOnly = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 0.0))
        )
        assertEquals("G 100%", ViveCodingService.formatShortCriticalText(gptOnly, DisplayMetricMode.REMAINING, true, now))
        assertEquals("GPT 100%", ViveCodingService.formatNowBarTitle(gptOnly, DisplayMetricMode.REMAINING, true, "VIBE", now))

        val gemFull = snapshotWith(
            agyWindows = listOf(window("gem_5h", usedPercent = 0.0, group = "Gemini"))
        )
        val gemChip = ViveCodingService.formatShortCriticalText(gemFull, DisplayMetricMode.REMAINING, true, now)
        assertEquals("GM100%", gemChip)
        assertEquals("GEMINI 100%", ViveCodingService.formatNowBarTitle(gemFull, DisplayMetricMode.REMAINING, true, "VIBE", now))
        assertTrue(gemChip.length <= ViveCodingService.MAX_SHORT_CRITICAL_TEXT_LEN)

        val gemPartial = snapshotWith(
            agyWindows = listOf(window("gem_5h", usedPercent = 28.0, group = "Gemini"))
        )
        assertEquals("GM 72%", ViveCodingService.formatShortCriticalText(gemPartial, DisplayMetricMode.REMAINING, true, now))
        assertEquals("GEMINI 72%", ViveCodingService.formatNowBarTitle(gemPartial, DisplayMetricMode.REMAINING, true, "VIBE", now))
    }

    @Test
    fun `respects USED display mode while still targeting lowest remaining 5h window`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 15.0)), // 85% remaining
            claudeWindows = listOf(window("cld_5h", usedPercent = 73.0)) // 27% remaining (most urgent)
        )

        val chip = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.USED, true, now)
        val title = ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.USED, true, "VIBE", now)
        assertEquals("C 73%", chip)
        assertEquals("CLAUDE 73%", title)
    }

    @Test
    fun `applies auto reset before selecting lowest 5h window`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 40.0, resetsAt = futureReset)), // 60% rem
            claudeWindows = listOf(
                window("cld_5h", usedPercent = 95.0, resetsAt = pastReset), // auto-reset -> 100% rem
                window("cld_wk", usedPercent = 100.0, kind = WindowKind.WEEKLY, resetsAt = pastReset) // auto-reset -> 100% rem
            )
        )

        val chip = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now)
        val title = ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, true, "VIBE", now)
        assertEquals("G 60%", chip)
        assertEquals("GPT 60%", title)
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
            "AGY C/GPT 18%",
            ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, splitAntigravity = true, nowEpochMs = now)
        )
        assertEquals(
            "GM 18%",
            ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, splitAntigravity = false, nowEpochMs = now)
        )
        assertEquals(
            "GEMINI 18%",
            ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, splitAntigravity = false, nowEpochMs = now)
        )
    }

    @Test
    fun `skips service when 5h quota is 0 percent and picks next lowest usable`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 38.0)), // 62% remaining
            claudeWindows = listOf(window("cld_5h", usedPercent = 100.0)), // 0% remaining -> skip
            agyWindows = listOf(window("gem_5h", usedPercent = 10.0, group = "Gemini")) // 90% remaining
        )

        assertEquals("G 62%", ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now))
        assertEquals("GPT 62%", ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, true, "VIBE", now))

        // 99.7% used rounds to 0% remaining -> also treated as exhausted and skipped
        val snapRoundedZero = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 38.0)),
            claudeWindows = listOf(window("cld_5h", usedPercent = 99.7)),
            agyWindows = listOf(window("gem_5h", usedPercent = 10.0, group = "Gemini"))
        )
        assertEquals("G 62%", ViveCodingService.formatShortCriticalText(snapRoundedZero, DisplayMetricMode.REMAINING, true, now))
        assertEquals("GPT 62%", ViveCodingService.formatNowBarTitle(snapRoundedZero, DisplayMetricMode.REMAINING, true, "VIBE", now))
    }

    @Test
    fun `skips service when weekly quota is 0 percent even if 5h is high`() {
        val snap = snapshotWith(
            codexWindows = listOf(
                window("gpt_5h", usedPercent = 38.0), // 62% remaining
                window("gpt_wk", usedPercent = 40.0, kind = WindowKind.WEEKLY) // 60% remaining
            ),
            claudeWindows = listOf(
                window("cld_5h", usedPercent = 20.0), // 80% remaining
                window("cld_wk", usedPercent = 100.0, kind = WindowKind.WEEKLY) // 0% weekly -> blocked, skip
            ),
            agyWindows = listOf(
                window("gem_5h", usedPercent = 10.0, group = "Gemini") // 90% remaining
            )
        )

        assertEquals("G 62%", ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now))
        assertEquals("GPT 62%", ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, true, "VIBE", now))
    }

    @Test
    fun `skips exhausted Antigravity Claude-GPT group without hiding usable Gemini group`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 15.0)), // 85% remaining
            agyWindows = listOf(
                window("gem_5h", usedPercent = 28.0, group = "Gemini"), // 72% remaining
                window("gem_wk", usedPercent = 30.0, group = "Gemini", kind = WindowKind.WEEKLY),
                window("cgpt_5h", usedPercent = 100.0, group = "Claude/GPT"), // 0% remaining -> skip
                window("cgpt_wk", usedPercent = 50.0, group = "Claude/GPT", kind = WindowKind.WEEKLY)
            )
        )

        assertEquals("GM 72%", ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now))
        assertEquals("GEMINI 72%", ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, true, "VIBE", now))
    }

    @Test
    fun `falls back to 0 percent instead of VIBE when all configured services are exhausted`() {
        val snap = snapshotWith(
            codexWindows = listOf(window("gpt_5h", usedPercent = 100.0)), // 0% rem
            claudeWindows = listOf(
                window("cld_5h", usedPercent = 20.0), // 80% 5h rem
                window("cld_wk", usedPercent = 100.0, kind = WindowKind.WEEKLY) // 0% weekly rem
            )
        )

        val chipRem = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.REMAINING, true, now)
        val titleRem = ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.REMAINING, true, "VIBE", now)
        assertFalse(chipRem == "VIBE")
        assertFalse(chipRem.contains("80"))
        assertFalse(titleRem.contains("80"))
        assertTrue(chipRem == "G 0%" || chipRem == "C 0%")
        assertTrue(titleRem == "GPT 0%" || titleRem == "CLAUDE 0%")

        val chipUsed = ViveCodingService.formatShortCriticalText(snap, DisplayMetricMode.USED, true, now)
        val titleUsed = ViveCodingService.formatNowBarTitle(snap, DisplayMetricMode.USED, true, "VIBE", now)
        assertTrue(chipUsed == "G 100%" || chipUsed == "C 100%")
        assertTrue(titleUsed == "GPT 100%" || titleUsed == "CLAUDE 100%")
    }

    @Test
    fun `falls back to VIBE when no 5h windows exist`() {
        val empty = snapshotWith(
            codexWindows = listOf(window("gpt_wk", usedPercent = 50.0, kind = WindowKind.WEEKLY))
        )
        assertEquals("VIBE", ViveCodingService.formatShortCriticalText(empty, DisplayMetricMode.REMAINING, true, now))
        assertEquals("VIBE 1:32", ViveCodingService.formatNowBarTitle(empty, DisplayMetricMode.REMAINING, true, "VIBE 1:32", now))
    }

    @Test
    fun `pins Android 16 promoted ongoing extra key`() {
        assertEquals("android.requestPromotedOngoing", ViveCodingService.EXTRA_REQUEST_PROMOTED_ONGOING)
    }
}
