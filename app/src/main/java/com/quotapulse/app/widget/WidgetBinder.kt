package com.quotapulse.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.widget.RemoteViews
import com.quotapulse.app.MainActivity
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WidgetTheme
import com.quotapulse.app.ui.components.QuotaEntry
import com.quotapulse.app.ui.components.fillFraction
import com.quotapulse.app.ui.components.isLow
import com.quotapulse.app.ui.components.shown

/** Shared binding helpers for the B-style RemoteViews widgets. */
object WidgetBinder {

    fun palette(context: Context, settings: AppSettings): WidgetPalette {
        val dark = when (settings.widgetTheme) {
            WidgetTheme.DARK -> true
            WidgetTheme.LIGHT -> false
            WidgetTheme.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        val alpha = (settings.widgetOpacityPercent.coerceIn(0, 100) * 255 / 100).coerceIn(0, 255)
        return WidgetPalette.of(dark).copy(alpha = alpha)
    }

    /** Background image + opacity (RemoteViews can't set a drawable's alpha directly). */
    fun bindBackground(views: RemoteViews, bgViewId: Int, p: WidgetPalette) {
        views.setImageViewResource(bgViewId, p.background)
        views.setInt(bgViewId, "setImageAlpha", p.alpha)
    }

    fun widthDp(manager: AppWidgetManager, id: Int, fallback: Int): Int {
        val w = manager.getAppWidgetOptions(id)?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
        return if (w > 0) w else fallback
    }

    fun needsLogin(entry: QuotaEntry) = entry.quota.status == ProviderStatus.UNAUTHENTICATED

    fun numberText(context: Context, w: QuotaWindow?, settings: AppSettings): String =
        w?.shown(settings)?.toString() ?: context.getString(R.string.state_none)

    fun numberColor(w: QuotaWindow?, settings: AppSettings, p: WidgetPalette): Int = when {
        w == null -> p.none
        w.isLow(settings) -> p.alert
        else -> p.text
    }

    /** "↻ 2H14 · WK 81" */
    fun meta(context: Context, entry: QuotaEntry, settings: AppSettings, nowMs: Long): String =
        listOfNotNull(
            entry.w5h?.let { TimeFormatter.formatResetShort(it.resetsAtEpochMs, nowMs) }?.takeIf { it.isNotBlank() },
            entry.w7d?.let { context.getString(R.string.unit_weekly, it.shown(settings)) }
        ).joinToString(" · ")

    fun syncLabel(context: Context, snapshot: QuotaSnapshot, isRefreshing: Boolean, nowMs: Long): String = when {
        isRefreshing -> "↻"
        snapshot.isDemoData -> context.getString(R.string.sample_badge)
        snapshot.lastSyncedEpochMs <= 0L -> context.getString(R.string.state_none)
        nowMs - snapshot.lastSyncedEpochMs >= 60 * 60_000L -> TimeFormatter.formatAgo(snapshot.lastSyncedEpochMs, nowMs)
        else -> TimeFormatter.formatClockTime(snapshot.lastSyncedEpochMs)
    }

    fun bindNumber(context: Context, views: RemoteViews, viewId: Int, w: QuotaWindow?, settings: AppSettings, p: WidgetPalette, heightDp: Float) {
        views.setImageViewBitmap(
            viewId,
            WidgetBarRenderer.renderNumber(context, numberText(context, w, settings), heightDp, numberColor(w, settings, p))
        )
    }

    fun bindBar(context: Context, views: RemoteViews, viewId: Int, w: QuotaWindow?, settings: AppSettings, p: WidgetPalette, widthDp: Float) {
        val low = w?.isLow(settings) == true
        views.setImageViewBitmap(
            viewId,
            WidgetBarRenderer.renderDots(
                context, widthDp.coerceAtLeast(40f), 6f,
                w?.fillFraction(settings),
                if (low) p.alertDot else p.fill,
                p.track
            )
        )
    }

    fun openAppIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun refreshIntent(context: Context, provider: Class<*>, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, provider).apply { action = WidgetUpdater.ACTION_REFRESH_WIDGET },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
