package com.quotapulse.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.ui.components.headlineEntries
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
            intArrayOf(R.id.col_1, R.id.iv_c1_num, R.id.tv_c1_label),
            intArrayOf(R.id.col_2, R.id.iv_c2_num, R.id.tv_c2_label),
            intArrayOf(R.id.col_3, R.id.iv_c3_num, R.id.tv_c3_label)
        )

        fun updateWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, isRefreshing: Boolean) {
            val app = context.applicationContext as QuotaPulseApp
            val snapshot = app.store.loadSnapshot()
            val settings = app.store.loadSettings()
            val now = System.currentTimeMillis()
            val p = WidgetBinder.palette(settings)

            val views = RemoteViews(context.packageName, R.layout.widget_compact_three)
            views.setInt(R.id.compact3_root, "setBackgroundResource", p.background)

            val shortLabels = listOf(R.string.svc_short_gpt, R.string.svc_short_claude, R.string.svc_short_gemini)
            val refreshPi = WidgetBinder.refreshIntent(context, CompactThreeWidgetProvider::class.java, 5000 + appWidgetId)
            headlineEntries(snapshot, now).forEachIndexed { i, entry ->
                val ids = COLS[i]
                val label = context.getString(shortLabels[i])
                views.setTextViewText(ids[2], if (isRefreshing) "↻ $label" else label)
                val login = WidgetBinder.needsLogin(entry)
                views.setTextColor(ids[2], if (login) p.alert else p.text)
                WidgetBinder.bindNumber(context, views, ids[1], if (login) null else entry.w5h, settings, p, 22f)
                views.setOnClickPendingIntent(ids[1], refreshPi)
            }
            views.setOnClickPendingIntent(R.id.compact3_root, WidgetBinder.openAppIntent(context, 4000 + appWidgetId))
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
