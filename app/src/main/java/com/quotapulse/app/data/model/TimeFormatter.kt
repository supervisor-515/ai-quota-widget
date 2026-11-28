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

    fun formatResetAbsolute(epochMs: Long?): String {
        if (epochMs == null || epochMs <= 0L) return ""
        val fmt = SimpleDateFormat("M/d HH:mm", Locale.getDefault())
        return fmt.format(Date(epochMs))
    }
}
