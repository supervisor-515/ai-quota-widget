package com.quotapulse.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import android.view.View
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.ui.components.staleSinceMs
import com.quotapulse.app.ui.components.usageEta
import com.quotapulse.app.ui.components.QuotaEntry
import com.quotapulse.app.worker.QuotaRefreshWorker

/** 2×1 mini widget: GPT / CLD / GEM 5H numbers. Tap a number to refresh, the rest opens the app. */
class CompactThreeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { updateWidget(context, appWidgetManager, it, isRefreshing = false) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetUpdater.ACTION_REFRESH_WIDGET) {
            WidgetUpdater.updateAllWidgets(context, isRefreshing = true)
            QuotaRefreshWorker.triggerImmediateRefresh(context)
        }
    }

    companion object {
        private val COLS = listOf(
            intArrayOf(R.id.col_1, R.id.iv_c1_num, R.id.tv_c1_label, R.id.tv_c1_reset),
            intArrayOf(R.id.col_2, R.id.iv_c2_num, R.id.tv_c2_label, R.id.tv_c2_reset),
            intArrayOf(R.id.col_3, R.id.iv_c3_num, R.id.tv_c3_label, R.id.tv_c3_reset)
        )

        private fun shortLabel(target: SingleWidgetTarget): String = when (target) {
            SingleWidgetTarget.CODEX -> "GPT"
            SingleWidgetTarget.CLAUDE -> "CLD"
            SingleWidgetTarget.ANTIGRAVITY_COMBINED -> "AGY"
            SingleWidgetTarget.ANTIGRAVITY_GEMINI -> "GEM"
            SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT -> "C/GPT"
        }

        fun updateWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, isRefreshing: Boolean) {
            val app = context.applicationContext as QuotaPulseApp
            val snapshot = app.store.loadSnapshot()
            val settings = app.store.loadSettings()
            val history = app.store.loadHistory()
            val now = System.currentTimeMillis()
            val p = WidgetBinder.palette(context, settings)

            val views = RemoteViews(context.packageName, R.layout.widget_compact_three)
            WidgetBinder.bindBackground(views, R.id.compact3_root_bg, p)

            val refreshPi = WidgetBinder.refreshIntent(context, CompactThreeWidgetProvider::class.java, 5000 + appWidgetId)
            settings.normalizedCompactSlots().forEachIndexed { i, target ->
                val ids = COLS[i]
                val quota = snapshot[target.provider].withAutoResetApplied(now)
                val entry = QuotaEntry(
                    label = shortLabel(target),
                    shortLabel = shortLabel(target),
                    quota = quota,
                    w5h = quota.windowFor(WindowKind.FIVE_HOUR, target.groupFilter),
                    w7d = quota.windowFor(WindowKind.WEEKLY, target.groupFilter)
                )
                views.setTextViewText(ids[2], if (isRefreshing) "↻ ${entry.label}" else entry.label)
                val login = WidgetBinder.needsLogin(entry)
                views.setTextColor(ids[2], if (login) p.alert else p.text)
                WidgetBinder.bindNumber(context, views, ids[1], if (login) null else entry.w5h, settings, p, 22f)
                views.setOnClickPendingIntent(ids[1], refreshPi)
                val reset = entry.w5h?.let { TimeFormatter.formatWindowReset(it, now).removePrefix("↻ ") }.orEmpty()
                val stale = if (login) null else entry.staleSinceMs(settings, now)
                val eta = if (login || stale != null) null else entry.usageEta(history, now)?.ms
                if (stale != null) {
                    views.setViewVisibility(ids[3], View.VISIBLE)
                    views.setTextViewText(ids[3], "● ${TimeFormatter.formatAgo(stale, now)}")
                    views.setTextColor(ids[3], p.alert)
                } else if (eta != null) {
                    // A forecast depletion outranks the reset countdown in this tiny slot.
                    views.setViewVisibility(ids[3], View.VISIBLE)
                    views.setTextViewText(ids[3], TimeFormatter.formatUsageEtaShort(eta))
                    views.setTextColor(ids[3], p.alert)
                } else if (settings.compactThreeShowReset && reset.isNotBlank()) {
                    views.setViewVisibility(ids[3], View.VISIBLE)
                    views.setTextViewText(ids[3], reset)
                    views.setTextColor(ids[3], p.muted)
                } else {
                    views.setViewVisibility(ids[3], View.GONE)
                }
            }
            views.setOnClickPendingIntent(R.id.compact3_root, WidgetBinder.openAppIntent(context, 4000 + appWidgetId))
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
