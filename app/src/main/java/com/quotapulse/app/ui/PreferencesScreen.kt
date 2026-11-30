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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.ui.components.DotNumber
import com.quotapulse.app.ui.components.DotSwitch
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.PillButton
import com.quotapulse.app.ui.components.Segmented
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.InkLine
import com.quotapulse.app.ui.theme.InkTrack
import com.quotapulse.app.ui.theme.Paper
import com.quotapulse.app.ui.theme.PaperText
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun PreferencesScreen(
    settings: AppSettings,
    viveEndsAtMs: Long,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onToggleViveCoding: () -> Unit,
    onOpenStandby: () -> Unit,
    onAddViveQuickTile: () -> Unit,
    onDisplayMetricChange: (DisplayMetricMode) -> Unit,
    onSplitAntigravityChange: (Boolean) -> Unit,
    onRefreshIntervalChange: (Int) -> Unit,
    onWidgetDarkChange: (Boolean) -> Unit,
    onNotifyResetChange: (Boolean) -> Unit,
    onNotifyThresholdChange: (Boolean) -> Unit,
    onThresholdPercentChange: (Int) -> Unit,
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

        // VIVE card (paper)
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
                    PillButton(stringResource(R.string.settings_vive_tile), onAddViveQuickTile, Modifier.weight(1f), primary = false, onPaper = true, height = 40.dp)
                }
            }
            Spacer(Modifier.height(22.dp))
            HorizontalDivider(color = InkLine)
        }

        item {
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
            SettingRow(stringResource(R.string.settings_widget_theme)) {
                Segmented(
                    listOf(
                        false to stringResource(R.string.settings_widget_light),
                        true to stringResource(R.string.settings_widget_dark)
                    ),
                    settings.widgetDark,
                    onWidgetDarkChange
                )
            }
            SettingRow(stringResource(R.string.settings_reset_alert)) {
                DotSwitch(settings.notifyOnReset, onNotifyResetChange, stringResource(R.string.settings_reset_alert))
            }
        }

        // Low-quota warning + threshold (expressed as remaining %)
        item {
            SettingRow(stringResource(R.string.settings_low_alert), divider = !settings.notifyOnThreshold) {
                DotSwitch(settings.notifyOnThreshold, onNotifyThresholdChange, stringResource(R.string.settings_low_alert))
            }
            if (settings.notifyOnThreshold) {
                var remaining by remember(settings.thresholdUsedPercent) {
                    mutableFloatStateOf((100 - settings.thresholdUsedPercent).toFloat())
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Slider(
                        value = remaining,
                        onValueChange = { remaining = it },
                        onValueChangeFinished = { onThresholdPercentChange(100 - remaining.roundToInt()) },
                        valueRange = 5f..50f,
                        steps = 8,
                        colors = SliderDefaults.colors(
                            thumbColor = Fg,
                            activeTrackColor = Alert,
                            inactiveTrackColor = InkTrack,
                            activeTickColor = Alert,
                            inactiveTickColor = InkTrack
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(12.dp))
                    DotNumber(remaining.roundToInt().toString(), 22.sp, color = Alert)
                }
                HorizontalDivider(color = InkLine)
            }
        }

        // Widgets
        item {
            Spacer(Modifier.height(22.dp))
            Mono(stringResource(R.string.settings_add_widget), color = FgMuted, size = 10.sp)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.settings_widget_all), onPinCombinedWidget, Modifier.weight(1f), primary = false, height = 40.dp)
                PillButton(stringResource(R.string.settings_widget_mini), onPinCompactThreeWidget, Modifier.weight(1f), primary = false, height = 40.dp)
                PillButton(stringResource(R.string.settings_widget_single), onPinSingleWidget, Modifier.weight(1f), primary = false, height = 40.dp)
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
