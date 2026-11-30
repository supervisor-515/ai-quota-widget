package com.quotapulse.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.quotapulse.app.MainActivity
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.worker.QuotaRefreshWorker
import kotlin.math.roundToInt

/**
 * Ultra-compact 2x1 home screen widget displaying 3 customizable service slots
 * (default: GPT, Claude, Gemini).
 *
 * - Status dot color reflects live status (brand = OK, amber = STALE, red = ERROR/UNAUTH, gray = unconfigured).
 * - Optional compact reset countdown replaces "5h"/"7d" prefix when enabled in settings.
 * - Tap labels on the left to open the app; tap metric gauges on the right to trigger instant refresh.
 */
class CompactThreeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            updateWidget(context, appWidgetManager, id, isRefreshing = false)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetUpdater.ACTION_REFRESH_WIDGET) {
            WidgetUpdater.updateAllWidgets(context, isRefreshing = true)
            QuotaRefreshWorker.triggerImmediateRefresh(context)
        }
    }

    companion object {
        private data class RowIds(
            val labelBox: Int,
            val dotTv: Int,
            val labelTv: Int,
            val metricsBox: Int,
            val prefix5hTv: Int,
            val val5hTv: Int,
            val bar5hIv: Int,
            val prefix7dTv: Int,
            val val7dTv: Int,
            val bar7dIv: Int
        )

        private val ROW_IDS = listOf(
            RowIds(
                labelBox = R.id.box_c3_row1_label,
                dotTv = R.id.tv_c3_gpt_dot,
                labelTv = R.id.tv_c3_gpt_label,
                metricsBox = R.id.box_c3_gpt_metrics,
                prefix5hTv = R.id.tv_c3_gpt_5h_prefix,
                val5hTv = R.id.tv_c3_gpt_5h,
                bar5hIv = R.id.iv_c3_gpt_5h,
                prefix7dTv = R.id.tv_c3_gpt_7d_prefix,
                val7dTv = R.id.tv_c3_gpt_7d,
                bar7dIv = R.id.iv_c3_gpt_7d
            ),
            RowIds(
                labelBox = R.id.box_c3_row2_label,
                dotTv = R.id.tv_c3_claude_dot,
                labelTv = R.id.tv_c3_claude_label,
                metricsBox = R.id.box_c3_claude_metrics,
                prefix5hTv = R.id.tv_c3_claude_5h_prefix,
                val5hTv = R.id.tv_c3_claude_5h,
                bar5hIv = R.id.iv_c3_claude_5h,
                prefix7dTv = R.id.tv_c3_claude_7d_prefix,
                val7dTv = R.id.tv_c3_claude_7d,
                bar7dIv = R.id.iv_c3_claude_7d
            ),
            RowIds(
                labelBox = R.id.box_c3_row3_label,
                dotTv = R.id.tv_c3_gemini_dot,
                labelTv = R.id.tv_c3_gemini_label,
                metricsBox = R.id.box_c3_gemini_metrics,
                prefix5hTv = R.id.tv_c3_gemini_5h_prefix,
                val5hTv = R.id.tv_c3_gemini_5h,
                bar5hIv = R.id.iv_c3_gemini_5h,
                prefix7dTv = R.id.tv_c3_gemini_7d_prefix,
                val7dTv = R.id.tv_c3_gemini_7d,
                bar7dIv = R.id.iv_c3_gemini_7d
            )
        )

        fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            isRefreshing: Boolean
        ) {
            val app = context.applicationContext as QuotaPulseApp
            val snapshot = app.store.loadSnapshot()
            val settings = app.store.loadSettings()
            val mode = settings.displayMetricMode
            val palette = WidgetBarRenderer.resolvePalette(context, settings)
            val slots = settings.normalizedCompactSlots()
            val showReset = settings.compactThreeShowReset
            val now = System.currentTimeMillis()

            val views = RemoteViews(context.packageName, R.layout.widget_compact_three)

            // Apply theme & opacity
            views.setImageViewResource(R.id.iv_c3_bg, palette.cardBgRes)
            views.setInt(R.id.iv_c3_bg, "setImageAlpha", palette.bgAlpha)

            // Tap root/labels -> open app
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                4000 + appWidgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.compact3_root, openAppPi)

            // Tap metric gauges -> instant manual refresh
            val refreshIntent = Intent(context, CompactThreeWidgetProvider::class.java).apply {
                action = WidgetUpdater.ACTION_REFRESH_WIDGET
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                5000 + appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            slots.forEachIndexed { idx, target ->
                val row = ROW_IDS[idx]
                val quota = snapshot[target.provider].withAutoResetApplied(now)
                val brandColor = WidgetBarRenderer.resolveBrandColor(target, palette.isLight)
                val dotColor = if (isRefreshing) {
                    brandColor
                } else {
                    WidgetBarRenderer.resolveStatusDotColor(quota.status, brandColor)
                }

                views.setTextViewText(row.dotTv, if (isRefreshing) "↻" else "●")
                views.setTextColor(row.dotTv, dotColor)
                views.setTextViewText(row.labelTv, target.compactLabel)
                views.setTextColor(row.labelTv, brandColor)

                bindMiniCell(
                    views = views,
                    prefixTvId = row.prefix5hTv,
                    tvId = row.val5hTv,
                    ivId = row.bar5hIv,
                    defaultPrefix = "5h",
                    window = quota.windowFor(WindowKind.FIVE_HOUR, target.groupFilter),
                    brandColor = brandColor,
                    palette = palette,
                    mode = mode,
                    showReset = showReset,
                    nowMs = now
                )
                bindMiniCell(
                    views = views,
                    prefixTvId = row.prefix7dTv,
                    tvId = row.val7dTv,
                    ivId = row.bar7dIv,
                    defaultPrefix = "7d",
                    window = quota.windowFor(WindowKind.WEEKLY, target.groupFilter),
                    brandColor = brandColor,
                    palette = palette,
                    mode = mode,
                    showReset = showReset,
                    nowMs = now
                )

                views.setOnClickPendingIntent(row.labelBox, openAppPi)
                views.setOnClickPendingIntent(row.metricsBox, refreshPi)
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun bindMiniCell(
            views: RemoteViews,
            prefixTvId: Int,
            tvId: Int,
            ivId: Int,
            defaultPrefix: String,
            window: QuotaWindow?,
            brandColor: Int,
            palette: WidgetPalette,
            mode: DisplayMetricMode,
            showReset: Boolean,
            nowMs: Long
        ) {
            views.setTextColor(prefixTvId, palette.textMuted)
            if (window == null) {
                views.setTextViewText(prefixTvId, defaultPrefix)
                views.setTextViewText(tvId, "--%")
                views.setTextColor(tvId, palette.textMuted)
                views.setImageViewBitmap(
                    ivId,
                    WidgetBarRenderer.renderBar(
                        fillPercent = null,
                        usedPercentForColor = null,
                        brandColor = brandColor,
                        widthPx = 120,
                        heightPx = 10,
                        trackColor = palette.trackColor
                    )
                )
                return
            }

            val prefixLabel = if (showReset) {
                val cd = TimeFormatter.formatCountdown(window.resetsAtEpochMs, window.resetText, nowMs)
                compactCountdown(cd).ifBlank { defaultPrefix }
            } else {
                defaultPrefix
            }
            views.setTextViewText(prefixTvId, prefixLabel)

            val pct = window.displayPercent(mode)
            views.setTextViewText(tvId, "${pct.roundToInt()}%")
            views.setTextColor(
                tvId,
                WidgetBarRenderer.resolvePercentTextColor(window.clampedUsedPercent, palette.textPrimary, palette.textMuted)
            )
            views.setImageViewBitmap(
                ivId,
                WidgetBarRenderer.renderBar(
                    fillPercent = pct,
                    usedPercentForColor = window.clampedUsedPercent,
                    brandColor = brandColor,
                    widthPx = 120,
                    heightPx = 10,
                    trackColor = palette.trackColor
                )
            )
        }

        private fun compactCountdown(full: String): String {
            if (full.isBlank()) return ""
            if (full == "곧 리셋" || full == "리셋됨") return "0m"
            return full.substringBefore(" ")
        }
    }
}
