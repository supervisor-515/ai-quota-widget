package com.quotapulse.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.quotapulse.app.MainActivity
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.worker.QuotaRefreshWorker
import kotlin.math.roundToInt

class AllQuotaWidgetProvider : AppWidgetProvider() {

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
            val palette = WidgetBarRenderer.resolvePalette(context, settings)
            val now = System.currentTimeMillis()

            val views = RemoteViews(context.packageName, R.layout.widget_all_quota)

            // Apply theme & opacity
            views.setImageViewResource(R.id.iv_widget_bg, palette.cardBgRes)
            views.setInt(R.id.iv_widget_bg, "setImageAlpha", palette.bgAlpha)
            views.setTextColor(R.id.tv_widget_title, palette.titleColor)
            views.setTextColor(R.id.tv_widget_mode, palette.textSecondary)
            views.setTextColor(R.id.tv_widget_updated, palette.textMuted)
            views.setInt(R.id.btn_widget_refresh, "setBackgroundResource", palette.btnBgRes)
            views.setInt(R.id.btn_widget_refresh, "setColorFilter", palette.iconTint)

            listOf(R.id.row_codex, R.id.row_claude, R.id.row_agy_primary, R.id.row_agy_secondary).forEach { rowId ->
                views.setInt(rowId, "setBackgroundResource", palette.rowBgRes)
            }

            // Header
            val modeLabel = if (mode == DisplayMetricMode.REMAINING) "남은 한도" else "사용량"
            views.setTextViewText(
                R.id.tv_widget_mode,
                if (snapshot.isDemoData) "$modeLabel · 샘플" else modeLabel
            )
            views.setTextViewText(
                R.id.tv_widget_updated,
                if (isRefreshing) "동기화 중..." else TimeFormatter.formatClockTime(snapshot.lastSyncedEpochMs)
            )

            // Click widget root -> open app
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                appWidgetId,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openAppPi)

            // Click refresh button -> immediate refresh
            val refreshIntent = Intent(context, AllQuotaWidgetProvider::class.java).apply {
                action = WidgetUpdater.ACTION_REFRESH_WIDGET
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                1000 + appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_widget_refresh, refreshPi)

            // Row 1: Codex
            val codex = snapshot[ProviderId.CODEX].withAutoResetApplied(now)
            bindRow(
                views = views,
                titleId = R.id.tv_codex_name,
                metaId = R.id.tv_codex_meta,
                val5hId = R.id.tv_codex_5h_val,
                reset5hId = R.id.tv_codex_5h_reset,
                bar5hId = R.id.iv_codex_5h_bar,
                val7dId = R.id.tv_codex_7d_val,
                reset7dId = R.id.tv_codex_7d_reset,
                bar7dId = R.id.iv_codex_7d_bar,
                title = "● Codex",
                meta = formatMeta(codex),
                w5h = codex.windowFor(WindowKind.FIVE_HOUR),
                w7d = codex.windowFor(WindowKind.WEEKLY),
                brandColor = WidgetBarRenderer.resolveBrandColor(SingleWidgetTarget.CODEX, palette.isLight),
                palette = palette,
                mode = mode,
                nowMs = now
            )

            // Row 2: Claude Code
            val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(now)
            bindRow(
                views = views,
                titleId = R.id.tv_claude_name,
                metaId = R.id.tv_claude_meta,
                val5hId = R.id.tv_claude_5h_val,
                reset5hId = R.id.tv_claude_5h_reset,
                bar5hId = R.id.iv_claude_5h_bar,
                val7dId = R.id.tv_claude_7d_val,
                reset7dId = R.id.tv_claude_7d_reset,
                bar7dId = R.id.iv_claude_7d_bar,
                title = "● Claude Code",
                meta = formatMeta(claude),
                w5h = claude.windowFor(WindowKind.FIVE_HOUR),
                w7d = claude.windowFor(WindowKind.WEEKLY),
                brandColor = WidgetBarRenderer.resolveBrandColor(SingleWidgetTarget.CLAUDE, palette.isLight),
                palette = palette,
                mode = mode,
                nowMs = now
            )

            // Row 3 & 4: Antigravity (split Gemini + Claude/GPT or combined)
            val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(now)
            val agyGemColor = WidgetBarRenderer.resolveBrandColor(SingleWidgetTarget.ANTIGRAVITY_GEMINI, palette.isLight)
            val agyCgColor = WidgetBarRenderer.resolveBrandColor(SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT, palette.isLight)
            if (settings.splitAntigravityGroups) {
                views.setViewVisibility(R.id.row_agy_secondary, View.VISIBLE)
                bindRow(
                    views = views,
                    titleId = R.id.tv_agy1_name,
                    metaId = R.id.tv_agy1_meta,
                    val5hId = R.id.tv_agy1_5h_val,
                    reset5hId = R.id.tv_agy1_5h_reset,
                    bar5hId = R.id.iv_agy1_5h_bar,
                    val7dId = R.id.tv_agy1_7d_val,
                    reset7dId = R.id.tv_agy1_7d_reset,
                    bar7dId = R.id.iv_agy1_7d_bar,
                    title = "● AGY · Gemini",
                    meta = formatMeta(agy),
                    w5h = agy.windowFor(WindowKind.FIVE_HOUR, "Gemini"),
                    w7d = agy.windowFor(WindowKind.WEEKLY, "Gemini"),
                    brandColor = agyGemColor,
                    palette = palette,
                    mode = mode,
                    nowMs = now
                )
                bindRow(
                    views = views,
                    titleId = R.id.tv_agy2_name,
                    metaId = R.id.tv_agy2_meta,
                    val5hId = R.id.tv_agy2_5h_val,
                    reset5hId = R.id.tv_agy2_5h_reset,
                    bar5hId = R.id.iv_agy2_5h_bar,
                    val7dId = R.id.tv_agy2_7d_val,
                    reset7dId = R.id.tv_agy2_7d_reset,
                    bar7dId = R.id.iv_agy2_7d_bar,
                    title = "● AGY · Claude/GPT",
                    meta = if (agy.status == ProviderStatus.OK) "분리 표시" else "",
                    w5h = agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT"),
                    w7d = agy.windowFor(WindowKind.WEEKLY, "Claude/GPT"),
                    brandColor = agyCgColor,
                    palette = palette,
                    mode = mode,
                    nowMs = now
                )
            } else {
                views.setViewVisibility(R.id.row_agy_secondary, View.GONE)
                bindRow(
                    views = views,
                    titleId = R.id.tv_agy1_name,
                    metaId = R.id.tv_agy1_meta,
                    val5hId = R.id.tv_agy1_5h_val,
                    reset5hId = R.id.tv_agy1_5h_reset,
                    bar5hId = R.id.iv_agy1_5h_bar,
                    val7dId = R.id.tv_agy1_7d_val,
                    reset7dId = R.id.tv_agy1_7d_reset,
                    bar7dId = R.id.iv_agy1_7d_bar,
                    title = "● Antigravity (agy)",
                    meta = formatMeta(agy),
                    w5h = agy.windowFor(WindowKind.FIVE_HOUR),
                    w7d = agy.windowFor(WindowKind.WEEKLY),
                    brandColor = agyGemColor,
                    palette = palette,
                    mode = mode,
                    nowMs = now
                )
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun bindRow(
            views: RemoteViews,
            titleId: Int,
            metaId: Int,
            val5hId: Int,
            reset5hId: Int,
            bar5hId: Int,
            val7dId: Int,
            reset7dId: Int,
            bar7dId: Int,
            title: String,
            meta: String,
            w5h: QuotaWindow?,
            w7d: QuotaWindow?,
            brandColor: Int,
            palette: WidgetPalette,
            mode: DisplayMetricMode,
            nowMs: Long
        ) {
            views.setTextViewText(titleId, title)
            views.setTextColor(titleId, brandColor)
            views.setTextViewText(metaId, meta)
            views.setTextColor(metaId, palette.textMuted)

            bindMetricCell(views, val5hId, reset5hId, bar5hId, "5h", w5h, brandColor, palette, mode, nowMs)
            bindMetricCell(views, val7dId, reset7dId, bar7dId, "7d", w7d, brandColor, palette, mode, nowMs)
        }

        private fun bindMetricCell(
            views: RemoteViews,
            valId: Int,
            resetId: Int,
            barId: Int,
            prefix: String,
            window: QuotaWindow?,
            brandColor: Int,
            palette: WidgetPalette,
            mode: DisplayMetricMode,
            nowMs: Long
        ) {
            views.setTextColor(resetId, palette.textSecondary)
            if (window == null) {
                views.setTextViewText(valId, "$prefix --%")
                views.setTextColor(valId, palette.textMuted)
                views.setTextViewText(resetId, "")
                views.setImageViewBitmap(
                    barId,
                    WidgetBarRenderer.renderBar(null, null, brandColor, trackColor = palette.trackColor)
                )
                return
            }

            val displayPct = window.displayPercent(mode)
            views.setTextViewText(valId, "$prefix ${displayPct.roundToInt()}%")
            views.setTextColor(
                valId,
                WidgetBarRenderer.resolvePercentTextColor(window.clampedUsedPercent, palette.textPrimary, palette.textMuted)
            )
            views.setTextViewText(
                resetId,
                TimeFormatter.formatCountdown(window.resetsAtEpochMs, window.resetText, nowMs)
            )
            views.setImageViewBitmap(
                barId,
                WidgetBarRenderer.renderBar(
                    fillPercent = displayPct,
                    usedPercentForColor = window.clampedUsedPercent,
                    brandColor = brandColor,
                    trackColor = palette.trackColor
                )
            )
        }

        private fun formatMeta(quota: ProviderQuota): String {
            return when (quota.status) {
                ProviderStatus.OK -> quota.planLabel ?: quota.sourceUsed ?: "연결됨"
                ProviderStatus.STALE -> "캐시 · 재시도 필요"
                ProviderStatus.UNAUTHENTICATED -> "재로그인 필요"
                ProviderStatus.ERROR -> "오류"
                ProviderStatus.NOT_CONFIGURED -> "미연동"
            }
        }
    }
}
