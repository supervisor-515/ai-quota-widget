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
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.worker.QuotaRefreshWorker
import kotlin.math.roundToInt

/**
 * Ultra-compact 2x1 home screen widget displaying exactly 3 rows:
 *   1. GPT (Codex) 5h & 7d
 *   2. Claude 5h & 7d
 *   3. Gemini (Antigravity Gemini group only — excludes AGY Claude/GPT) 5h & 7d
 *
 * Tap a label on the left to open the app; tap any gauge area on the right to trigger instant refresh.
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
            val now = System.currentTimeMillis()

            val views = RemoteViews(context.packageName, R.layout.widget_compact_three)

            val gpt = snapshot[ProviderId.CODEX].withAutoResetApplied(now)
            val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(now)
            val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(now)

            views.setTextViewText(R.id.tv_c3_gpt_label, if (isRefreshing) "↻ GPT" else "● GPT")
            views.setTextViewText(R.id.tv_c3_claude_label, if (isRefreshing) "↻ Claude" else "● Claude")
            views.setTextViewText(R.id.tv_c3_gemini_label, if (isRefreshing) "↻ Gemini" else "● Gemini")

            // Row 1: GPT (Codex)
            bindMiniPair(
                views = views,
                tv5h = R.id.tv_c3_gpt_5h,
                iv5h = R.id.iv_c3_gpt_5h,
                tv7d = R.id.tv_c3_gpt_7d,
                iv7d = R.id.iv_c3_gpt_7d,
                w5h = gpt.windowFor(WindowKind.FIVE_HOUR),
                w7d = gpt.windowFor(WindowKind.WEEKLY),
                brandColor = WidgetBarRenderer.COLOR_CODEX,
                mode = mode
            )

            // Row 2: Claude
            bindMiniPair(
                views = views,
                tv5h = R.id.tv_c3_claude_5h,
                iv5h = R.id.iv_c3_claude_5h,
                tv7d = R.id.tv_c3_claude_7d,
                iv7d = R.id.iv_c3_claude_7d,
                w5h = claude.windowFor(WindowKind.FIVE_HOUR),
                w7d = claude.windowFor(WindowKind.WEEKLY),
                brandColor = WidgetBarRenderer.COLOR_CLAUDE,
                mode = mode
            )

            // Row 3: Gemini (AGY Gemini group ONLY — explicitly ignores AGY Claude/GPT)
            bindMiniPair(
                views = views,
                tv5h = R.id.tv_c3_gemini_5h,
                iv5h = R.id.iv_c3_gemini_5h,
                tv7d = R.id.tv_c3_gemini_7d,
                iv7d = R.id.iv_c3_gemini_7d,
                w5h = agy.windowFor(WindowKind.FIVE_HOUR, "Gemini"),
                w7d = agy.windowFor(WindowKind.WEEKLY, "Gemini"),
                brandColor = WidgetBarRenderer.COLOR_AGY_GEMINI,
                mode = mode
            )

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
            views.setOnClickPendingIntent(R.id.tv_c3_gpt_label, openAppPi)
            views.setOnClickPendingIntent(R.id.tv_c3_claude_label, openAppPi)
            views.setOnClickPendingIntent(R.id.tv_c3_gemini_label, openAppPi)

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
            views.setOnClickPendingIntent(R.id.box_c3_gpt_metrics, refreshPi)
            views.setOnClickPendingIntent(R.id.box_c3_claude_metrics, refreshPi)
            views.setOnClickPendingIntent(R.id.box_c3_gemini_metrics, refreshPi)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun bindMiniPair(
            views: RemoteViews,
            tv5h: Int,
            iv5h: Int,
            tv7d: Int,
            iv7d: Int,
            w5h: QuotaWindow?,
            w7d: QuotaWindow?,
            brandColor: Int,
            mode: DisplayMetricMode
        ) {
            bindMiniCell(views, tv5h, iv5h, w5h, brandColor, mode)
            bindMiniCell(views, tv7d, iv7d, w7d, brandColor, mode)
        }

        private fun bindMiniCell(
            views: RemoteViews,
            tvId: Int,
            ivId: Int,
            window: QuotaWindow?,
            brandColor: Int,
            mode: DisplayMetricMode
        ) {
            if (window == null) {
                views.setTextViewText(tvId, "--%")
                views.setTextColor(tvId, WidgetBarRenderer.COLOR_TEXT_MUTED)
                views.setImageViewBitmap(
                    ivId,
                    WidgetBarRenderer.renderBar(null, null, brandColor, widthPx = 120, heightPx = 10)
                )
                return
            }

            val pct = window.displayPercent(mode)
            views.setTextViewText(tvId, "${pct.roundToInt()}%")
            views.setTextColor(tvId, WidgetBarRenderer.resolvePercentTextColor(window.clampedUsedPercent))
            views.setImageViewBitmap(
                ivId,
                WidgetBarRenderer.renderBar(
                    fillPercent = pct,
                    usedPercentForColor = window.clampedUsedPercent,
                    brandColor = brandColor,
                    widthPx = 120,
                    heightPx = 10
                )
            )
        }
    }
}
