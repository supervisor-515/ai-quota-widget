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
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.worker.QuotaRefreshWorker
import kotlin.math.roundToInt

class SingleProviderWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            updateWidget(context, appWidgetManager, id, isRefreshing = false)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val app = context.applicationContext as QuotaPulseApp
        appWidgetIds.forEach { id ->
            app.store.deleteSingleWidgetTarget(id)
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
            val target = app.store.loadSingleWidgetTarget(appWidgetId)
            val mode = settings.displayMetricMode
            val now = System.currentTimeMillis()
            val quota = snapshot[target.provider].withAutoResetApplied(now)

            val brandColor = when (target) {
                SingleWidgetTarget.CODEX -> WidgetBarRenderer.COLOR_CODEX
                SingleWidgetTarget.CLAUDE -> WidgetBarRenderer.COLOR_CLAUDE
                SingleWidgetTarget.ANTIGRAVITY_COMBINED,
                SingleWidgetTarget.ANTIGRAVITY_GEMINI -> WidgetBarRenderer.COLOR_AGY_GEMINI
                SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT -> WidgetBarRenderer.COLOR_AGY_CLAUDE_GPT
            }

            val views = RemoteViews(context.packageName, R.layout.widget_single_quota)
            views.setTextViewText(R.id.tv_single_title, target.shortTitle)
            views.setTextColor(R.id.tv_single_title, brandColor)

            val w5h = quota.windowFor(WindowKind.FIVE_HOUR, target.groupFilter)
            val w7d = quota.windowFor(WindowKind.WEEKLY, target.groupFilter)

            if (w5h != null) {
                val pct = w5h.displayPercent(mode)
                views.setTextViewText(R.id.tv_single_5h_val, "5h ${pct.roundToInt()}%")
                views.setTextColor(R.id.tv_single_5h_val, WidgetBarRenderer.resolvePercentTextColor(w5h.clampedUsedPercent))
                views.setTextViewText(
                    R.id.tv_single_5h_reset,
                    TimeFormatter.formatCountdown(w5h.resetsAtEpochMs, w5h.resetText, now)
                )
                views.setImageViewBitmap(
                    R.id.iv_single_5h_bar,
                    WidgetBarRenderer.renderBar(pct, w5h.clampedUsedPercent, brandColor)
                )
            } else {
                views.setTextViewText(R.id.tv_single_5h_val, "5h --%")
                views.setTextColor(R.id.tv_single_5h_val, WidgetBarRenderer.COLOR_TEXT_MUTED)
                views.setTextViewText(R.id.tv_single_5h_reset, "")
                views.setImageViewBitmap(
                    R.id.iv_single_5h_bar,
                    WidgetBarRenderer.renderBar(null, null, brandColor)
                )
            }

            if (w7d != null) {
                val pct = w7d.displayPercent(mode)
                views.setTextViewText(R.id.tv_single_7d_val, "7d ${pct.roundToInt()}%")
                views.setTextColor(R.id.tv_single_7d_val, WidgetBarRenderer.resolvePercentTextColor(w7d.clampedUsedPercent))
                views.setTextViewText(
                    R.id.tv_single_7d_reset,
                    TimeFormatter.formatCountdown(w7d.resetsAtEpochMs, w7d.resetText, now)
                )
                views.setImageViewBitmap(
                    R.id.iv_single_7d_bar,
                    WidgetBarRenderer.renderBar(pct, w7d.clampedUsedPercent, brandColor)
                )
            } else {
                views.setTextViewText(R.id.tv_single_7d_val, "7d --%")
                views.setTextColor(R.id.tv_single_7d_val, WidgetBarRenderer.COLOR_TEXT_MUTED)
                views.setTextViewText(R.id.tv_single_7d_reset, "")
                views.setImageViewBitmap(
                    R.id.iv_single_7d_bar,
                    WidgetBarRenderer.renderBar(null, null, brandColor)
                )
            }

            val modeShort = if (mode == DisplayMetricMode.REMAINING) "남음" else "사용"
            val footer = when {
                isRefreshing -> "동기화 중..."
                quota.status == ProviderStatus.NOT_CONFIGURED -> "탭하여 연동"
                quota.status == ProviderStatus.UNAUTHENTICATED -> "재로그인 필요"
                quota.status == ProviderStatus.STALE -> "캐시 · ${TimeFormatter.formatClockTime(quota.updatedAtEpochMs)}"
                else -> "$modeShort · ${TimeFormatter.formatClockTime(snapshot.lastSyncedEpochMs)}"
            }
            views.setTextViewText(R.id.tv_single_footer, footer)

            // Open app on root click
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                2000 + appWidgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.single_widget_root, openAppPi)

            // Manual refresh button
            val refreshIntent = Intent(context, SingleProviderWidgetProvider::class.java).apply {
                action = WidgetUpdater.ACTION_REFRESH_WIDGET
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                3000 + appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_single_refresh, refreshPi)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
