package com.quotapulse.app.notification

import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.WindowKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEvaluatorTest {

    private fun snapshotWith(used5h: Double, resetsAtMs: Long = 1000_000L): QuotaSnapshot =
        QuotaSnapshot(
            providers = mapOf(
                ProviderId.CLAUDE to ProviderQuota(
                    provider = ProviderId.CLAUDE,
                    status = ProviderStatus.OK,
                    windows = listOf(
                        QuotaWindow(
                            id = "claude_5h",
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
    fun thresholdAndResetAlerts_areEdgeTriggeredWithoutSpam() {
        val settings = AppSettings(
            notifyOnReset = true,
            notifyOnThreshold = true,
            thresholdUsedPercent = 80
        )

        // 1. First sync establishes baseline -> no notification
        val r1 = AlertEvaluator.evaluate(snapshotWith(50.0), emptyMap(), settings)
        assertTrue(r1.events.isEmpty())

        // 2. Crosses 80% -> fires THRESHOLD_REACHED once
        val r2 = AlertEvaluator.evaluate(snapshotWith(85.0), r1.updatedStates, settings)
        assertEquals(1, r2.events.size)
        assertEquals(AlertType.THRESHOLD_REACHED, r2.events[0].type)

        // 3. Stays above 80% -> does NOT re-fire
        val r3 = AlertEvaluator.evaluate(snapshotWith(92.0), r2.updatedStates, settings)
        assertTrue(r3.events.isEmpty())

        // 4. Drops to 0% after reset -> fires RESET_COMPLETED and re-arms threshold
        val r4 = AlertEvaluator.evaluate(snapshotWith(0.0, resetsAtMs = 2000_000L), r3.updatedStates, settings)
        assertEquals(1, r4.events.size)
        assertEquals(AlertType.RESET_COMPLETED, r4.events[0].type)

        // 5. Crosses 80% again in new window -> fires THRESHOLD_REACHED again
        val r5 = AlertEvaluator.evaluate(snapshotWith(82.0, resetsAtMs = 2000_000L), r4.updatedStates, settings)
        assertEquals(1, r5.events.size)
        assertEquals(AlertType.THRESHOLD_REACHED, r5.events[0].type)
    }

    @Test
    fun demoSnapshot_neverTriggersAlerts() {
        val settings = AppSettings(notifyOnReset = true, notifyOnThreshold = true, thresholdUsedPercent = 80)
        val demo = snapshotWith(95.0).copy(isDemoData = true)
        val r = AlertEvaluator.evaluate(demo, emptyMap(), settings)
        assertTrue(r.events.isEmpty())
    }
}
