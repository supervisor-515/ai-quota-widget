package com.quotapulse.app.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.WidgetTheme

data class WidgetPalette(
    val isLight: Boolean,
    val cardBgRes: Int,
    val rowBgRes: Int,
    val btnBgRes: Int,
    val bgAlpha: Int,
    val titleColor: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val trackColor: Int,
    val iconTint: Int
)

/**
 * Renders lightweight (~11 KB) crisp rounded pill progress bars as Bitmaps for RemoteViews,
 * ensuring identical visual styling across Android 8~15 launchers without ProgressBar tint bugs.
 */
object WidgetBarRenderer {

    const val COLOR_CODEX = 0xFF10B981.toInt()
    const val COLOR_CLAUDE = 0xFFE07A5F.toInt()
    const val COLOR_AGY_GEMINI = 0xFF38BDF8.toInt()
    const val COLOR_AGY_CLAUDE_GPT = 0xFF818CF8.toInt()
    const val COLOR_CODEX_LIGHT = 0xFF059669.toInt()
    const val COLOR_CLAUDE_LIGHT = 0xFFC2593F.toInt()
    const val COLOR_AGY_GEMINI_LIGHT = 0xFF0284C7.toInt()
    const val COLOR_AGY_CLAUDE_GPT_LIGHT = 0xFF4F46E5.toInt()

    const val COLOR_WARN = 0xFFF59E0B.toInt()
    const val COLOR_DANGER = 0xFFEF4444.toInt()
    const val COLOR_TRACK = 0xFF232E40.toInt()
    const val COLOR_TRACK_LIGHT = 0xFFE2E8F0.toInt()
    const val COLOR_TEXT_NORMAL = 0xFFF1F5F9.toInt()
    const val COLOR_TEXT_MUTED = 0xFF64748B.toInt()

    fun resolvePalette(context: Context, settings: AppSettings): WidgetPalette {
        val isLight = when (settings.widgetTheme) {
            WidgetTheme.LIGHT -> true
            WidgetTheme.DARK -> false
            WidgetTheme.SYSTEM -> {
                val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                nightMask != Configuration.UI_MODE_NIGHT_YES
            }
        }
        val opacityPct = settings.widgetOpacityPercent.coerceIn(0, 100)
        val alpha = (opacityPct * 255 / 100).coerceIn(0, 255)

        return if (isLight) {
            WidgetPalette(
                isLight = true,
                cardBgRes = R.drawable.widget_card_bg_light,
                rowBgRes = R.drawable.widget_row_bg_light,
                btnBgRes = R.drawable.widget_btn_bg_light,
                bgAlpha = alpha,
                titleColor = 0xFF0F172A.toInt(),
                textPrimary = 0xFF0F172A.toInt(),
                textSecondary = 0xFF475569.toInt(),
                textMuted = 0xFF64748B.toInt(),
                trackColor = COLOR_TRACK_LIGHT,
                iconTint = 0xFF334155.toInt()
            )
        } else {
            WidgetPalette(
                isLight = false,
                cardBgRes = R.drawable.widget_card_bg,
                rowBgRes = R.drawable.widget_row_bg,
                btnBgRes = R.drawable.widget_btn_bg,
                bgAlpha = alpha,
                titleColor = 0xFFF8FAFC.toInt(),
                textPrimary = COLOR_TEXT_NORMAL,
                textSecondary = 0xFF94A3B8.toInt(),
                textMuted = COLOR_TEXT_MUTED,
                trackColor = COLOR_TRACK,
                iconTint = 0xFFCBD5E1.toInt()
            )
        }
    }

    fun resolveBrandColor(target: SingleWidgetTarget, isLight: Boolean = false): Int = when (target) {
        SingleWidgetTarget.CODEX -> if (isLight) COLOR_CODEX_LIGHT else COLOR_CODEX
        SingleWidgetTarget.CLAUDE -> if (isLight) COLOR_CLAUDE_LIGHT else COLOR_CLAUDE
        SingleWidgetTarget.ANTIGRAVITY_COMBINED,
        SingleWidgetTarget.ANTIGRAVITY_GEMINI -> if (isLight) COLOR_AGY_GEMINI_LIGHT else COLOR_AGY_GEMINI
        SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT -> if (isLight) COLOR_AGY_CLAUDE_GPT_LIGHT else COLOR_AGY_CLAUDE_GPT
    }

    fun resolveStatusDotColor(status: ProviderStatus, brandColor: Int): Int = when (status) {
        ProviderStatus.OK -> brandColor
        ProviderStatus.STALE -> COLOR_WARN
        ProviderStatus.UNAUTHENTICATED,
        ProviderStatus.ERROR -> COLOR_DANGER
        ProviderStatus.NOT_CONFIGURED -> COLOR_TEXT_MUTED
    }

    fun resolveStatusColor(usedPercent: Double?, brandColor: Int): Int {
        if (usedPercent == null) return COLOR_TEXT_MUTED
        return when {
            usedPercent >= 90.0 -> COLOR_DANGER
            usedPercent >= 75.0 -> COLOR_WARN
            else -> brandColor
        }
    }

    fun resolvePercentTextColor(
        usedPercent: Double?,
        normalColor: Int = COLOR_TEXT_NORMAL,
        mutedColor: Int = COLOR_TEXT_MUTED
    ): Int {
        if (usedPercent == null) return mutedColor
        return when {
            usedPercent >= 90.0 -> COLOR_DANGER
            usedPercent >= 75.0 -> COLOR_WARN
            else -> normalColor
        }
    }

    fun renderBar(
        fillPercent: Double?,
        usedPercentForColor: Double?,
        brandColor: Int,
        widthPx: Int = 200,
        heightPx: Int = 14,
        trackColor: Int = COLOR_TRACK
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = heightPx / 2f

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor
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
