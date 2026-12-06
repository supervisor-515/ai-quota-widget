package com.quotapulse.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TimeFormatterTest {

    @Test
    fun formatCountdown_formatsMinutesHoursDays() {
        val now = 1_700_000_000_000L
        assertEquals("곧 리셋", TimeFormatter.formatCountdown(now + 30_000L, nowEpochMs = now))
        assertEquals("45m", TimeFormatter.formatCountdown(now + 45 * 60_000L, nowEpochMs = now))
        assertEquals("2h 15m", TimeFormatter.formatCountdown(now + (2 * 60 + 15) * 60_000L, nowEpochMs = now))
        assertEquals("3d 5h", TimeFormatter.formatCountdown(now + (3 * 24 + 5) * 3600_000L, nowEpochMs = now))
    }

    @Test
    fun parseTimestamp_handlesIsoAndEpoch() {
        assertNotNull(TimeFormatter.parseTimestampToEpochMs("2026-11-28T05:00:00Z"))
        assertEquals(1790000000_000L, TimeFormatter.parseTimestampToEpochMs("1790000000"))
        assertEquals(1790000000_123L, TimeFormatter.parseTimestampToEpochMs("1790000000123"))
    }

    @Test
    fun formatWeekly_appendsResetCountdown() {
        val now = 1_700_000_000_000L
        val w = QuotaWindow(id = "7d", label = "WK", kind = WindowKind.WEEKLY, usedPercent = 19.0,
            resetsAtEpochMs = now + (3 * 24 + 4) * 3600_000L)
        assertEquals("WK 81 ↻3D04", TimeFormatter.formatWeekly(81, w, now))
        assertEquals("WK 81", TimeFormatter.formatWeekly(81, w.copy(resetsAtEpochMs = null), now))
        assertEquals("WK 81 ↻2d 3h", TimeFormatter.formatWeekly(81, w.copy(resetsAtEpochMs = null, resetText = "2d 3h"), now))
    }
}
