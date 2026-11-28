package com.quotapulse.app.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * Renders lightweight (~11 KB) crisp rounded pill progress bars as Bitmaps for RemoteViews,
 * ensuring identical visual styling across Android 8~15 launchers without ProgressBar tint bugs.
 */
object WidgetBarRenderer {

    const val COLOR_CODEX = 0xFF10B981.toInt()
    const val COLOR_CLAUDE = 0xFFE07A5F.toInt()
    const val COLOR_AGY_GEMINI = 0xFF38BDF8.toInt()
    const val COLOR_AGY_CLAUDE_GPT = 0xFF818CF8.toInt()
    const val COLOR_WARN = 0xFFF59E0B.toInt()
    const val COLOR_DANGER = 0xFFEF4444.toInt()
    const val COLOR_TRACK = 0xFF232E40.toInt()
    const val COLOR_TEXT_NORMAL = 0xFFF1F5F9.toInt()
    const val COLOR_TEXT_MUTED = 0xFF64748B.toInt()

    fun resolveStatusColor(usedPercent: Double?, brandColor: Int): Int {
        if (usedPercent == null) return COLOR_TEXT_MUTED
        return when {
            usedPercent >= 90.0 -> COLOR_DANGER
            usedPercent >= 75.0 -> COLOR_WARN
            else -> brandColor
        }
    }

    fun resolvePercentTextColor(usedPercent: Double?): Int {
        if (usedPercent == null) return COLOR_TEXT_MUTED
        return when {
            usedPercent >= 90.0 -> COLOR_DANGER
            usedPercent >= 75.0 -> COLOR_WARN
            else -> COLOR_TEXT_NORMAL
        }
    }

    fun renderBar(
        fillPercent: Double?,
        usedPercentForColor: Double?,
        brandColor: Int,
        widthPx: Int = 200,
        heightPx: Int = 14
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = heightPx / 2f

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TRACK
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()),
            radius,
            radius,
            trackPaint
        )

        if (fillPercent != null && fillPercent > 0.0) {
            val clamped = fillPercent.coerceIn(0.0, 100.0)
            val fillWidth = ((clamped / 100.0) * widthPx).toFloat().coerceAtLeast(heightPx.toFloat())
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = resolveStatusColor(usedPercentForColor, brandColor)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(
                RectF(0f, 0f, fillWidth.coerceAtMost(widthPx.toFloat()), heightPx.toFloat()),
                radius,
                radius,
                fillPaint
            )
        }
        return bitmap
    }
}
