package com.quotapulse.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WidgetTheme
import com.quotapulse.app.ui.components.DotNumber
import com.quotapulse.app.ui.components.DotSwitch
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.PillButton
import com.quotapulse.app.ui.components.Segmented
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.InkLine
import com.quotapulse.app.ui.theme.InkTrack
import com.quotapulse.app.ui.theme.Paper
import com.quotapulse.app.ui.theme.PaperText
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PreferencesScreen(
    settings: AppSettings,
    viveEndsAtMs: Long,
    hasNotificationPermission: Boolean,
    canPostPromotedNotifications: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenPromotedNotificationSettings: () -> Unit,
    onToggleViveCoding: () -> Unit,
    onExtendViveCoding: () -> Unit,
    onOpenStandby: () -> Unit,
    onVibeDurationChange: (Int) -> Unit,
    onVibeIntervalChange: (Int) -> Unit,
    onVibePauseScreenOffChange: (Boolean) -> Unit,
    onAddViveQuickTile: () -> Unit,
    onDisplayMetricChange: (DisplayMetricMode) -> Unit,
    onSplitAntigravityChange: (Boolean) -> Unit,
    onWidgetThemeChange: (WidgetTheme) -> Unit,
    onWidgetOpacityChange: (Int) -> Unit,
    onCompactSlotChange: (slotIndex: Int, target: SingleWidgetTarget) -> Unit,
    onCompactShowResetChange: (Boolean) -> Unit,
    onRefreshIntervalChange: (Int) -> Unit,
    onNotifyResetChange: (Boolean) -> Unit,
    onNotifyThresholdChange: (Boolean) -> Unit,
    onThresholdPercentChange: (Int) -> Unit,
    onNotifyCriticalChange: (Boolean) -> Unit,
    onNotifyEtaChange: (Boolean) -> Unit,
    onEtaAlertMinutesChange: (Int) -> Unit,
    onCriticalThresholdPercentChange: (Int) -> Unit,
    onToggleNotifyProvider: (ProviderId) -> Unit,
    onNotifyFiveHourChange: (Boolean) -> Unit,
    onNotifyWeeklyChange: (Boolean) -> Unit,
    onQuietHoursEnabledChange: (Boolean) -> Unit,
    onQuietHoursRangeChange: (startHour: Int, endHour: Int) -> Unit,
    onSendTestNotification: () -> Unit,
    onPinCompactThreeWidget: () -> Unit,
    onPinCombinedWidget: () -> Unit,
    onPinSingleWidget: () -> Unit,
    onLoadDemo: () -> Unit
) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(viveEndsAtMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(30_000L)
        }
    }
    val viveActive = viveEndsAtMs > nowMs

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp)
    ) {
        item {
            Mono(stringResource(R.string.settings_header), bold = true, spacing = 2.sp)
            Spacer(Modifier.height(22.dp))
        }

        // VIBE card (paper)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Paper)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Mono(stringResource(R.string.settings_vive), color = PaperText, bold = true, size = 12.sp)
                    Spacer(Modifier.width(10.dp))
                    DotNumber(
                        text = if (viveActive) TimeFormatter.formatViveClock(viveEndsAtMs - nowMs) else stringResource(R.string.tile_off_sub),
                        size = 22.sp,
                        color = PaperText,
                        modifier = Modifier.weight(1f)
                    )
                    DotSwitch(viveActive, { onToggleViveCoding() }, stringResource(R.string.settings_vive), onPaper = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.settings_vive_standby), onOpenStandby, Modifier.weight(1f), onPaper = true, height = 40.dp)
                    if (viveActive) {
                        PillButton(stringResource(R.string.home_vive_extend), onExtendViveCoding, primary = false, onPaper = true, height = 40.dp)
                    }
                    PillButton(stringResource(R.string.settings_vive_tile), onAddViveQuickTile, Modifier.weight(1f), primary = false, onPaper = true, height = 40.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            SettingRow(stringResource(R.string.settings_vive_duration)) {
                Segmented(listOf(30 to "30M", 60 to "1H", 120 to "2H", 240 to "4H"), settings.vibeDurationMinutes, onVibeDurationChange)
            }
            SettingRow(stringResource(R.string.settings_vive_interval)) {
                Segmented(listOf(1 to "1M", 3 to "3M", 5 to "5M"), settings.vibeIntervalMinutes, onVibeIntervalChange)
            }
            SettingRow(stringResource(R.string.settings_vive_sleep)) {
                DotSwitch(settings.vibePauseWhenScreenOff, onVibePauseScreenOffChange, stringResource(R.string.settings_vive_sleep))
            }
            if (com.quotapulse.app.service.ViveCodingService.isLiveUpdatesSupported()) {
                SettingRow(stringResource(R.string.settings_vive_live_notif)) {
                    PillButton(
                        text = stringResource(
                            if (canPostPromotedNotifications) R.string.settings_vive_live_on
                            else R.string.settings_vive_live_setup
                        ),
                        onClick = onOpenPromotedNotificationSettings,
                        primary = !canPostPromotedNotifications,
                        height = 32.dp
                    )
                }
            }
        }

        // Display & refresh
        item {
            Section()
            SettingRow(stringResource(R.string.settings_metric)) {
                Segmented(
                    listOf(
                        DisplayMetricMode.REMAINING to stringResource(R.string.metric_remaining),
                        DisplayMetricMode.USED to stringResource(R.string.metric_used)
                    ),
                    settings.displayMetricMode,
                    onDisplayMetricChange
                )
            }
            SettingRow(stringResource(R.string.settings_refresh)) {
                Segmented(
                    listOf(
                        15 to stringResource(R.string.settings_refresh_15m),
                        30 to stringResource(R.string.settings_refresh_30m),
                        60 to stringResource(R.string.settings_refresh_1h),
                        0 to stringResource(R.string.settings_refresh_off)
                    ),
                    settings.refreshIntervalMinutes,
                    onRefreshIntervalChange
                )
            }
            SettingRow(stringResource(R.string.settings_agy_split)) {
                DotSwitch(settings.splitAntigravityGroups, onSplitAntigravityChange, stringResource(R.string.settings_agy_split))
            }
        }

        // Widgets
        item {
            Section()
            SettingRow(stringResource(R.string.settings_widget_theme)) {
                Segmented(
                    listOf(
                        WidgetTheme.LIGHT to stringResource(R.string.settings_widget_light),
                        WidgetTheme.DARK to stringResource(R.string.settings_widget_dark),
                        WidgetTheme.SYSTEM to stringResource(R.string.settings_widget_system)
                    ),
                    settings.widgetTheme,
                    onWidgetThemeChange
                )
            }
            ValueSlider(
                label = stringResource(R.string.settings_widget_opacity),
                value = settings.widgetOpacityPercent,
                range = 40..100,
                color = Fg,
                onDone = onWidgetOpacityChange
            )
            SettingRow(stringResource(R.string.settings_widget_slots)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    settings.normalizedCompactSlots().forEachIndexed { idx, target ->
                        val all = SingleWidgetTarget.entries
                        PillButton(
                            text = slotLabel(target),
                            onClick = { onCompactSlotChange(idx, all[(all.indexOf(target) + 1) % all.size]) },
                            primary = false,
                            height = 32.dp
                        )
                    }
                }
            }
            SettingRow(stringResource(R.string.settings_widget_show_reset)) {
                DotSwitch(settings.compactThreeShowReset, onCompactShowResetChange, stringResource(R.string.settings_widget_show_reset))
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.settings_widget_all), onPinCombinedWidget, Modifier.weight(1f), primary = false, height = 40.dp)
                PillButton(stringResource(R.string.settings_widget_mini), onPinCompactThreeWidget, Modifier.weight(1f), primary = false, height = 40.dp)
                PillButton(stringResource(R.string.settings_widget_single), onPinSingleWidget, Modifier.weight(1f), primary = false, height = 40.dp)
            }
        }

        // Alerts
        item {
            Section()
            SettingRow(stringResource(R.string.settings_reset_alert)) {
                DotSwitch(settings.notifyOnReset, onNotifyResetChange, stringResource(R.string.settings_reset_alert))
            }
            SettingRow(stringResource(R.string.settings_low_alert), divider = !settings.notifyOnThreshold) {
                DotSwitch(settings.notifyOnThreshold, onNotifyThresholdChange, stringResource(R.string.settings_low_alert))
            }
            if (settings.notifyOnThreshold) {
                // Shown as remaining %, stored as used %.
                ValueSlider(
                    label = null,
                    value = 100 - settings.thresholdUsedPercent,
                    range = 10..50,
                    color = Alert,
                    onDone = { onThresholdPercentChange(100 - it) }
                )
            }
            SettingRow(stringResource(R.string.settings_critical_alert), divider = !settings.notifyOnCritical) {
                DotSwitch(settings.notifyOnCritical, onNotifyCriticalChange, stringResource(R.string.settings_critical_alert))
            }
            if (settings.notifyOnCritical) {
                ValueSlider(
                    label = null,
                    value = 100 - settings.criticalThresholdUsedPercent,
                    range = 1..(100 - settings.thresholdUsedPercent - 5).coerceAtLeast(2),
                    color = Alert,
                    onDone = { onCriticalThresholdPercentChange(100 - it) }
                )
            }
            // Usage-time forecast: alert when the service would run out within N minutes of continued use.
            SettingRow(stringResource(R.string.settings_eta_alert), divider = !settings.notifyOnEta) {
                DotSwitch(settings.notifyOnEta, onNotifyEtaChange, stringResource(R.string.settings_eta_alert))
            }
            if (settings.notifyOnEta) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Segmented(
                        listOf(15, 30, 60, 120).map { it to stringResource(R.string.settings_eta_minutes, it) },
                        settings.etaAlertMinutes
                    ) { onEtaAlertMinutesChange(it) }
                }
                HorizontalDivider(color = InkLine)
            }
            SettingRow(stringResource(R.string.settings_alert_services)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(ProviderId.CODEX to "GPT", ProviderId.CLAUDE to "CLD", ProviderId.ANTIGRAVITY to "AGY").forEach { (p, label) ->
                        ToggleChip(label, p in settings.notifyProviders) { onToggleNotifyProvider(p) }
                    }
                }
            }
            SettingRow(stringResource(R.string.settings_alert_windows)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToggleChip(stringResource(R.string.unit_5h), settings.notifyFiveHour) { onNotifyFiveHourChange(!settings.notifyFiveHour) }
                    ToggleChip("WK", settings.notifyWeekly) { onNotifyWeeklyChange(!settings.notifyWeekly) }
                }
            }
            SettingRow(stringResource(R.string.settings_quiet), divider = !settings.quietHoursEnabled) {
                DotSwitch(settings.quietHoursEnabled, onQuietHoursEnabledChange, stringResource(R.string.settings_quiet))
            }
            if (settings.quietHoursEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Segmented(
                        listOf(23 to 8, 0 to 7, 22 to 7).map { (s, e) ->
                            (s to e) to String.format(Locale.US, "%02d→%02d", s, e)
                        },
                        settings.quietStartHour to settings.quietEndHour
                    ) { (s, e) -> onQuietHoursRangeChange(s, e) }
                }
                HorizontalDivider(color = InkLine)
            }
        }

        // Misc
        item {
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!hasNotificationPermission) {
                    PillButton(stringResource(R.string.settings_notif_perm), onRequestNotificationPermission, Modifier.weight(1f), height = 40.dp)
                }
                PillButton(stringResource(R.string.settings_test_notif), onSendTestNotification, Modifier.weight(1f), primary = false, height = 40.dp)
                PillButton(stringResource(R.string.onboard_sample), onLoadDemo, Modifier.weight(1f), primary = false, height = 40.dp)
            }
        }
    }
}

private fun slotLabel(target: SingleWidgetTarget): String = when (target) {
    SingleWidgetTarget.CODEX -> "GPT"
    SingleWidgetTarget.CLAUDE -> "CLD"
    SingleWidgetTarget.ANTIGRAVITY_COMBINED -> "AGY"
    SingleWidgetTarget.ANTIGRAVITY_GEMINI -> "GEM"
    SingleWidgetTarget.ANTIGRAVITY_CLAUDE_GPT -> "C/GPT"
}

@Composable
private fun Section() {
    Spacer(Modifier.height(22.dp))
    HorizontalDivider(color = InkLine)
}

@Composable
private fun ToggleChip(label: String, on: Boolean, onClick: () -> Unit) {
    PillButton(text = if (on) "● $label" else label, onClick = onClick, primary = on, height = 32.dp)
}

@Composable
private fun ValueSlider(label: String?, value: Int, range: IntRange, color: Color, onDone: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.coerceIn(range.first, range.last).toFloat()) }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (label != null) {
                Mono(label, size = 12.sp, spacing = 0.sp)
                Spacer(Modifier.width(12.dp))
            }
            Slider(
                value = v,
                onValueChange = { v = it },
                onValueChangeFinished = { onDone(v.roundToInt()) },
                valueRange = range.first.toFloat()..range.last.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Fg,
                    activeTrackColor = color,
                    inactiveTrackColor = InkTrack
                ),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            DotNumber(v.roundToInt().toString(), 22.sp, color = color)
        }
        HorizontalDivider(color = InkLine)
    }
}

@Composable
private fun SettingRow(label: String, divider: Boolean = true, control: @Composable () -> Unit) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Mono(label, size = 12.sp, spacing = 0.sp, modifier = Modifier.weight(1f))
            control()
        }
        if (divider) HorizontalDivider(color = InkLine)
    }
}

