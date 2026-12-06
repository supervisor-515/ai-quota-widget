package com.quotapulse.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.ui.components.quotaEntries
import com.quotapulse.app.worker.QuotaRefreshWorker

/** 4×3 combined widget: GPT / CLAUDE / AGY (split or combined), 5H number + dot bar, reset and WK meta. */
class AllQuotaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { updateWidget(context, appWidgetManager, it, isRefreshing = false) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        updateWidget(context, manager, id, isRefreshing = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetUpdater.ACTION_REFRESH_WIDGET) {
            WidgetUpdater.updateAllWidgets(context, isRefreshing = true)
            QuotaRefreshWorker.triggerImmediateRefresh(context)
        }
    }

    companion object {
        private val ROWS = listOf(
            intArrayOf(R.id.row_1, R.id.tv_r1_label, R.id.tv_r1_meta, R.id.iv_r1_num, R.id.iv_r1_bar),
            intArrayOf(R.id.row_2, R.id.tv_r2_label, R.id.tv_r2_meta, R.id.iv_r2_num, R.id.iv_r2_bar),
            intArrayOf(R.id.row_3, R.id.tv_r3_label, R.id.tv_r3_meta, R.id.iv_r3_num, R.id.iv_r3_bar),
            intArrayOf(R.id.row_4, R.id.tv_r4_label, R.id.tv_r4_meta, R.id.iv_r4_num, R.id.iv_r4_bar)
        )

        fun updateWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, isRefreshing: Boolean) {
            val app = context.applicationContext as QuotaPulseApp
            val snapshot = app.store.loadSnapshot()
            val settings = app.store.loadSettings()
            val history = app.store.loadHistory()
            val now = System.currentTimeMillis()
            val p = WidgetBinder.palette(context, settings)
            val barWidth = (WidgetBinder.widthDp(appWidgetManager, appWidgetId, 250) - 32).toFloat()

            val views = RemoteViews(context.packageName, R.layout.widget_all_quota)
            WidgetBinder.bindBackground(views, R.id.widget_root_bg, p)
            views.setTextColor(R.id.tv_w_title, p.text)
            views.setTextViewText(R.id.tv_w_sync, WidgetBinder.syncLabel(context, snapshot, isRefreshing, now))
            views.setTextColor(R.id.tv_w_sync, p.muted)
            views.setInt(R.id.btn_w_refresh, "setColorFilter", p.muted)

            val entries = quotaEntries(snapshot, settings.splitAntigravityGroups, now)
            ROWS.forEachIndexed { index, ids ->
                val entry = entries.getOrNull(index)
                if (entry == null) {
                    views.setViewVisibility(ids[0], View.GONE)
                    return@forEachIndexed
                }
                views.setViewVisibility(ids[0], View.VISIBLE)
                views.setTextViewText(ids[1], entry.label)
                if (WidgetBinder.needsLogin(entry)) {
                    views.setTextColor(ids[1], p.alert)
                    views.setTextViewText(ids[2], context.getString(R.string.state_login))
                    views.setTextColor(ids[2], p.alert)
                    WidgetBinder.bindNumber(context, views, ids[3], null, settings, p, 18f)
                } else {
                    views.setTextColor(ids[1], p.text)
                    views.setTextViewText(ids[2], WidgetBinder.meta(context, entry, settings, now, history, p.alert))
                    views.setTextColor(ids[2], p.muted)
                    WidgetBinder.bindNumber(context, views, ids[3], entry.w5h, settings, p, 18f)
                }
                WidgetBinder.bindBar(context, views, ids[4], entry.w5h, settings, p, barWidth)
            }

            views.setOnClickPendingIntent(R.id.widget_root, WidgetBinder.openAppIntent(context, appWidgetId))
            views.setOnClickPendingIntent(
                R.id.btn_w_refresh,
                WidgetBinder.refreshIntent(context, AllQuotaWidgetProvider::class.java, 1000 + appWidgetId)
            )
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
