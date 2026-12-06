package com.quotapulse.app.notification

import com.quotapulse.app.data.model.AppSettings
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

class AlertEvaluatorTest {

    private fun snapshotWith(
        used5h: Double,
        resetsAtMs: Long = 1000_000L,
        status: ProviderStatus = ProviderStatus.OK,
        provider: ProviderId = ProviderId.CLAUDE
    ): QuotaSnapshot =
        QuotaSnapshot(
            providers = mapOf(
                provider to ProviderQuota(
                    provider = provider,
                    status = status,
                    windows = listOf(
                        QuotaWindow(
                            id = "${provider.name.lowercase()}_5h",
                            label = "5시간",
                            kind = WindowKind.FIVE_HOUR,
                            usedPercent = used5h,
                            resetsAtEpochMs = resetsAtMs
                        )
                    )
                )
            ),
            isDemoData = false
        )

    @Test
    fun thresholdCriticalAndResetAlerts_areEdgeTriggeredWithoutSpam() {
        val settings = AppSettings(
            notifyOnReset = true,
            notifyOnThreshold = true,
            thresholdUsedPercent = 80,
            notifyOnCritical = true,
            criticalThresholdUsedPercent = 95,
            quietHoursEnabled = false
        )

        // 1. First sync establishes baseline -> no notification
        val r1 = AlertEvaluator.evaluate(snapshotWith(50.0), emptyMap(), settings, currentHour = 12)
        assertTrue(r1.events.isEmpty())

        // 2. Crosses 80% -> fires THRESHOLD_REACHED once
        val r2 = AlertEvaluator.evaluate(snapshotWith(85.0), r1.updatedStates, settings, currentHour = 12)
        assertEquals(1, r2.events.size)
        assertEquals(AlertType.THRESHOLD_REACHED, r2.events[0].type)

        // 3. Stays between 80% and 95% -> does NOT re-fire
        val r3 = AlertEvaluator.evaluate(snapshotWith(92.0), r2.updatedStates, settings, currentHour = 12)
        assertTrue(r3.events.isEmpty())

        // 4. Crosses 95% -> fires CRITICAL_THRESHOLD_REACHED once
        val r4 = AlertEvaluator.evaluate(snapshotWith(96.0), r3.updatedStates, settings, currentHour = 12)
        assertEquals(1, r4.events.size)
        assertEquals(AlertType.CRITICAL_THRESHOLD_REACHED, r4.events[0].type)

        // 5. Drops to 0% after reset -> fires RESET_COMPLETED and re-arms both tiers
        val r5 = AlertEvaluator.evaluate(snapshotWith(0.0, resetsAtMs = 2000_000L), r4.updatedStates, settings, currentHour = 12)
        assertEquals(1, r5.events.size)
        assertEquals(AlertType.RESET_COMPLETED, r5.events[0].type)

        // 6. Crosses 80% again in new window -> fires THRESHOLD_REACHED again
        val r6 = AlertEvaluator.evaluate(snapshotWith(82.0, resetsAtMs = 2000_000L), r5.updatedStates, settings, currentHour = 12)
        assertEquals(1, r6.events.size)
        assertEquals(AlertType.THRESHOLD_REACHED, r6.events[0].type)
    }

    @Test
    fun quietHoursAndProviderWindowFilters_suppressNotifications() {
        val baseSettings = AppSettings(
            notifyOnThreshold = true,
            thresholdUsedPercent = 80,
            quietHoursEnabled = true,
            quietStartHour = 23,
            quietEndHour = 8
        )
        val r1 = AlertEvaluator.evaluate(snapshotWith(40.0), emptyMap(), baseSettings, currentHour = 1)
        // Inside quiet hours (01:00) -> suppressed
        val r2 = AlertEvaluator.evaluate(snapshotWith(85.0), r1.updatedStates, baseSettings, currentHour = 1)
        assertTrue(r2.events.isEmpty())

        // Provider disabled -> suppressed
        val noClaudeSettings = AppSettings(
            notifyOnThreshold = true,
            thresholdUsedPercent = 80,
            notifyProviders = setOf(ProviderId.CODEX)
        )
        val r3 = AlertEvaluator.evaluate(snapshotWith(40.0), emptyMap(), noClaudeSettings, currentHour = 14)
        val r4 = AlertEvaluator.evaluate(snapshotWith(85.0), r3.updatedStates, noClaudeSettings, currentHour = 14)
        assertTrue(r4.events.isEmpty())

        // 5h window disabled -> suppressed
        val no5hSettings = AppSettings(
            notifyOnThreshold = true,
            thresholdUsedPercent = 80,
            notifyFiveHour = false
        )
        val r5 = AlertEvaluator.evaluate(snapshotWith(40.0), emptyMap(), no5hSettings, currentHour = 14)
        val r6 = AlertEvaluator.evaluate(snapshotWith(85.0), r5.updatedStates, no5hSettings, currentHour = 14)
        assertTrue(r6.events.isEmpty())
    }

    @Test
    fun projectedStaleReset_firesResetNotificationWhenOfflineAfterResetTime() {
        val settings = AppSettings(notifyOnReset = true, quietHoursEnabled = false)
        val r1 = AlertEvaluator.evaluate(
            snapshotWith(70.0, resetsAtMs = 1_000_000L),
            emptyMap(),
            settings,
            currentHour = 14
        )
        val staleAfterReset = snapshotWith(70.0, resetsAtMs = 1_000_000L, status = ProviderStatus.STALE)
        val r2 = AlertEvaluator.evaluate(
            snapshot = staleAfterReset,
            previousStates = r1.updatedStates,
            settings = settings,
            currentHour = 14,
            includeProjectedStale = true,
            nowEpochMs = 1_020_000L
        )
        assertEquals(1, r2.events.size)
        assertEquals(AlertType.RESET_COMPLETED, r2.events[0].type)
    }

    @Test
    fun demoSnapshot_neverTriggersAlerts() {
        val settings = AppSettings(notifyOnReset = true, notifyOnThreshold = true, thresholdUsedPercent = 80)
        val demo = snapshotWith(95.0).copy(isDemoData = true)
        val r = AlertEvaluator.evaluate(demo, emptyMap(), settings, currentHour = 12)
        assertTrue(r.events.isEmpty())
    }

    @Test
    fun etaAlert_firesOncePerCycleWhenForecastIsShort() {
        val now = 1_700_000_000_000L
        val min = 60_000L
        val settings = AppSettings(
            notifyOnThreshold = false,
            notifyOnCritical = false,
            notifyOnEta = true,
            etaAlertMinutes = 30,
            quietHoursEnabled = false
        )
        // 30 minutes of steady use: +10% -> 20%/active hour
        fun hist(end: Double) = mapOf(
            QuotaAnalytics.historyKey(ProviderId.CLAUDE, "claude_5h") to
                (0..6).map { QuotaHistoryPoint(now - 30 * min + it * 5 * min, end - 10.0 + it * 10.0 / 6) }
        )
        val reset = now + 4 * 60 * min
        val r1 = AlertEvaluator.evaluate(snapshotWith(60.0, reset), emptyMap(), settings, 12, nowEpochMs = now, history = hist(60.0))
        assertTrue(r1.events.isEmpty())
        // 40% left = 2H of use -> no alert yet
        val r2 = AlertEvaluator.evaluate(snapshotWith(60.0, reset), r1.updatedStates, settings, 12, nowEpochMs = now, history = hist(60.0))
        assertTrue(r2.events.isEmpty())
        // 8% left = 24 min of use -> alert
        val r3 = AlertEvaluator.evaluate(snapshotWith(92.0, reset), r2.updatedStates, settings, 12, nowEpochMs = now, history = hist(92.0))
        assertEquals(1, r3.events.size)
        assertEquals(AlertType.ETA_DEPLETION, r3.events[0].type)
        assertTrue(r3.events[0].etaMs!! in 20 * min..28 * min)
        // Still short -> no repeat
        val r4 = AlertEvaluator.evaluate(snapshotWith(94.0, reset), r3.updatedStates, settings, 12, nowEpochMs = now, history = hist(94.0))
        assertTrue(r4.events.isEmpty())
    }
}
