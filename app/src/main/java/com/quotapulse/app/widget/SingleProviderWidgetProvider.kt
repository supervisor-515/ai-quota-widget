package com.quotapulse.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.ui.components.QuotaEntry
import com.quotapulse.app.worker.QuotaRefreshWorker

/** 2×1 single-service widget: label, 5H dot bar, reset + WK meta, big 5H number. */
class SingleProviderWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { updateWidget(context, appWidgetManager, it, isRefreshing = false) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        updateWidget(context, manager, id, isRefreshing = false)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val app = context.applicationContext as QuotaPulseApp
        appWidgetIds.forEach { app.store.deleteSingleWidgetTarget(it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetUpdater.ACTION_REFRESH_WIDGET) {
            WidgetUpdater.updateAllWidgets(context, isRefreshing = true)
            QuotaRefreshWorker.triggerImmediateRefresh(context)
        }
    }

    companion object {
        fun updateWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, isRefreshing: Boolean) {
            val app = context.applicationContext as QuotaPulseApp
            val snapshot = app.store.loadSnapshot()
            val settings = app.store.loadSettings()
            val history = app.store.loadHistory()
            val target = app.store.loadSingleWidgetTarget(appWidgetId)
            val now = System.currentTimeMillis()
            val p = WidgetBinder.palette(context, settings)
            val quota = snapshot[target.provider].withAutoResetApplied(now)
            val entry = QuotaEntry(
                label = context.getString(labelRes(target)),
                shortLabel = target.shortTitle,
                quota = quota,
                w5h = quota.windowFor(WindowKind.FIVE_HOUR, target.groupFilter),
                w7d = quota.windowFor(WindowKind.WEEKLY, target.groupFilter)
            )
            val login = WidgetBinder.needsLogin(entry)
            val barWidth = (WidgetBinder.widthDp(appWidgetManager, appWidgetId, 150) * 0.55f)

            val views = RemoteViews(context.packageName, R.layout.widget_single_quota)
            WidgetBinder.bindBackground(views, R.id.single_widget_root_bg, p)
            views.setTextViewText(R.id.tv_single_title, if (isRefreshing) "↻ ${entry.label}" else entry.label)
            views.setTextColor(R.id.tv_single_title, if (login) p.alert else p.text)
            views.setTextViewText(
                R.id.tv_single_meta,
                if (login) context.getString(R.string.state_login) else WidgetBinder.meta(context, entry, settings, now, history, p.alert)
            )
            views.setTextColor(R.id.tv_single_meta, if (login) p.alert else p.muted)
            WidgetBinder.bindBar(context, views, R.id.iv_single_bar, entry.w5h, settings, p, barWidth)
            WidgetBinder.bindNumber(context, views, R.id.iv_single_num, if (login) null else entry.w5h, settings, p, 30f)

            views.setOnClickPendingIntent(R.id.single_widget_root, WidgetBinder.openAppIntent(context, 2000 + appWidgetId))
            views.setOnClickPendingIntent(
                R.id.iv_single_num,
                WidgetBinder.refreshIntent(context, SingleProviderWidgetProvider::class.java, 3000 + appWidgetId)
            )
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun labelRes(target: SingleWidgetTarget): Int = when (target) {
            SingleWidgetTarget.CODEX -> R.string.svc_gpt
            SingleWidgetTarget.CLAUDE -> R.string.svc_claude
            SingleWidgetTarget.ANTIGRAVITY_COMBINED -> R.string.svc_gemini
            SingleWidgetTarget.ANTIGRAVITY_GEMINI -> R.string.svc_agy_gemini
            SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT -> R.string.svc_agy_cgpt_short
        }
    }
}
