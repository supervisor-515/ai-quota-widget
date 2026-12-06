package com.quotapulse.app.data.model

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import kotlin.math.max

object TimeFormatter {

    fun parseTimestampToEpochMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        // Numeric epoch seconds or milliseconds
        trimmed.toDoubleOrNull()?.let { num ->
            if (num <= 0) return null
            return if (num > 1_000_000_000_000.0) num.toLong() else (num * 1000.0).toLong()
        }
        return try {
            Instant.parse(trimmed).toEpochMilli()
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(trimmed).toInstant().toEpochMilli()
            } catch (_: Exception) {
                null
            }
        }
    }

    fun formatCountdown(
        resetsAtEpochMs: Long?,
        fallbackText: String? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ): String {
        if (resetsAtEpochMs == null) {
            return fallbackText?.takeIf { it.isNotBlank() } ?: ""
        }
        val diffMs = resetsAtEpochMs - nowEpochMs
        if (diffMs <= 60_000L) return "곧 리셋"
        val totalMinutes = max(1L, diffMs / 60_000L)
        val days = totalMinutes / (60L * 24L)
        val hours = (totalMinutes % (60L * 24L)) / 60L
        val minutes = totalMinutes % 60L
        return when {
            days > 0L -> "${days}d ${hours}h"
            hours > 0L -> "${hours}h ${minutes}m"
            else -> "${minutes}m"
        }
    }

    fun formatClockTime(epochMs: Long): String {
        if (epochMs <= 0L) return "--:--"
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        return fmt.format(Date(epochMs))
    }

    /** B-style reset countdown: "↻ 2H14", "↻ 3D04", "" when unknown. */
    fun formatResetShort(resetsAtEpochMs: Long?, nowEpochMs: Long = System.currentTimeMillis()): String {
        if (resetsAtEpochMs == null) return ""
        val totalMin = max(0L, (resetsAtEpochMs - nowEpochMs) / 60_000L)
        val days = totalMin / (60L * 24L)
        val hours = (totalMin % (60L * 24L)) / 60L
        val minutes = totalMin % 60L
        return if (days > 0L) {
            String.format(Locale.US, "↻ %dD%02d", days, hours)
        } else {
            String.format(Locale.US, "↻ %dH%02d", hours, minutes)
        }
    }

    /**
     * Reset label for a window: exact countdown when the reset time is known,
     * otherwise the provider's own reset text (Antigravity often only gives "resets in 3h 20m").
     */
    fun formatWindowReset(window: QuotaWindow, nowEpochMs: Long = System.currentTimeMillis()): String {
        if (window.resetsAtEpochMs != null) return formatResetShort(window.resetsAtEpochMs, nowEpochMs)
        val text = window.resetText?.trim().orEmpty()
        return if (text.isNotEmpty()) "↻ $text" else ""
    }

    /** Weekly label with its reset: "WK 81 ↻3D04" (or "WK 81" when the reset is unknown). */
    fun formatWeekly(shown: Int, window: QuotaWindow, nowEpochMs: Long = System.currentTimeMillis()): String {
        val reset = formatWindowReset(window, nowEpochMs).replace("↻ ", "↻")
        return if (reset.isEmpty()) "WK $shown" else "WK $shown $reset"
    }

    /** Compact duration: "0H45", "2H14", "1D06". */
    fun formatDurationShort(ms: Long): String {
        val totalMin = max(0L, ms / 60_000L)
        val days = totalMin / (60L * 24L)
        return if (days > 0L) {
            String.format(Locale.US, "%dD%02d", days, (totalMin % (60L * 24L)) / 60L)
        } else {
            String.format(Locale.US, "%dH%02d", totalMin / 60L, totalMin % 60L)
        }
    }

    /** Usage-time depletion forecast label: "ETA 1H20". */
    fun formatUsageEta(ms: Long): String = "ETA ${formatDurationShort(ms)}"

    /** Elapsed time since last sync: "12M AGO" / "3H AGO". */
    fun formatAgo(epochMs: Long, nowEpochMs: Long = System.currentTimeMillis()): String {
        if (epochMs <= 0L) return "--"
        val min = max(0L, (nowEpochMs - epochMs) / 60_000L)
        return if (min < 60L) "${min}M AGO" else "${min / 60L}H AGO"
    }

    /** Vibe remaining clock: "1:32". */
    fun formatViveClock(remainingMs: Long): String {
        val totalMin = max(0L, (remainingMs + 59_999L) / 60_000L)
        return String.format(Locale.US, "%d:%02d", totalMin / 60L, totalMin % 60L)
    }

    fun formatResetAbsolute(epochMs: Long?): String {
        if (epochMs == null || epochMs <= 0L) return ""
        val fmt = SimpleDateFormat("M/d HH:mm", Locale.getDefault())
        return fmt.format(Date(epochMs))
    }
}
