package com.quotapulse.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.WidgetTheme
import com.quotapulse.app.service.ViveCodingService
import com.quotapulse.app.ui.theme.BorderSubtle
import com.quotapulse.app.ui.theme.CardSurfaceAlt
import com.quotapulse.app.ui.theme.CodexColor
import com.quotapulse.app.ui.theme.DangerColor
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.IndigoColor
import com.quotapulse.app.ui.theme.TextMuted
import com.quotapulse.app.ui.theme.TextPrimary
import com.quotapulse.app.ui.theme.TextSecondary
import com.quotapulse.app.ui.theme.WarnColor
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreferencesScreen(
    settings: AppSettings,
    viveEndsAtMs: Long,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onToggleViveCoding: () -> Unit,
    onExtendViveCoding: () -> Unit,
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
    // Live 30s ticker so Vibe Coding remaining time updates dynamically
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(viveEndsAtMs) {
        nowMs = System.currentTimeMillis()
    }

    val vibeActive = viveEndsAtMs > nowMs
    val compactSlots = settings.normalizedCompactSlots()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "위젯 및 알림 설정",
                color = TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "Vibe 코딩 모드, 위젯 테마·투명도·슬롯, 정확한 리셋 알림과 방해 금지 시간을 설정합니다.",
                color = TextMuted,
                fontSize = 12.sp
            )
        }

        // 0. Vibe 코딩 모드 (지속 시간·갱신 주기·화면 꺼짐 절전·+1시간 연장)
        item {
            val badge = if (vibeActive) {
                val remMin = ((viveEndsAtMs - nowMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                "${ViveCodingService.formatRemainingMinutes(remMin)} 남음"
            } else {
                "꺼짐"
            }
            SectionCard(
                title = "⚡ Vibe 코딩 실시간 모드",
                badgeText = badge,
                badgeColor = if (vibeActive) CodexColor else TextMuted
            ) {
                Text(
                    text = "상단 빠른 설정창의 'Vibe 코딩' 버튼이나 대시보드 상단 칩을 눌러 집중 코딩 동안 실시간으로 위젯·알림을 갱신합니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )

                Text("지속 시간", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30 to "30분", 60 to "1시간", 120 to "2시간", 240 to "4시간").forEach { (min, label) ->
                        FilterChip(
                            selected = settings.vibeDurationMinutes == min,
                            onClick = { onVibeDurationChange(min) },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                Text("갱신 주기 (AGY 웹은 배터리 보호를 위해 최소 3분 간격)", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "1분", 3 to "3분", 5 to "5분").forEach { (min, label) ->
                        FilterChip(
                            selected = settings.vibeIntervalMinutes == min,
                            onClick = { onVibeIntervalChange(min) },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                ToggleRow(
                    title = "화면 꺼짐 시 절전 일시 정지",
                    subtitle = "화면이 꺼져 있을 때는 폴링을 멈추고, 화면을 켜면 즉시 갱신하여 배터리와 429 제한을 보호합니다.",
                    checked = settings.vibePauseWhenScreenOff,
                    onCheckedChange = onVibePauseScreenOffChange
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onToggleViveCoding,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (vibeActive) WarnColor else CodexColor
                        )
                    ) {
                        Text(
                            text = if (vibeActive) "Vibe 코딩 중지" else "Vibe 코딩 지금 시작",
                            color = Color(0xFF041C14),
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (vibeActive) {
                        OutlinedButton(
                            onClick = onExtendViveCoding,
                            border = BorderStroke(1.dp, CodexColor)
                        ) {
                            Text("+1시간", color = CodexColor, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                OutlinedButton(
                    onClick = onAddViveQuickTile,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, GeminiColor)
                ) {
                    Text("상단 빠른 설정창에 'Vibe 코딩' 버튼 추가", color = GeminiColor)
                }
            }
        }

        // 1. Add Home Screen Widgets
        item {
            SectionCard(title = "홈 화면에 위젯 추가") {
                Text(
                    text = "2×1 미니 위젯은 선택한 3개 서비스를 초슬림하게 표시합니다. (왼쪽 이름 탭: 앱 열기 / 오른쪽 게이지 탭: 즉시 새로고침)",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Button(
                    onClick = onPinCompactThreeWidget,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = CodexColor)
                ) {
                    Text("2×1 미니 위젯 추가 (3개 맞춤 슬롯)", color = Color(0xFF041C14), fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onPinCombinedWidget,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, GeminiColor)
                ) {
                    Text("통합 위젯 (4×3) 홈 화면에 추가", color = GeminiColor)
                }
                OutlinedButton(
                    onClick = onPinSingleWidget,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, IndigoColor)
                ) {
                    Text("개별 컴팩트 위젯 (2×1) 홈 화면에 추가", color = IndigoColor)
                }
                OutlinedButton(
                    onClick = onLoadDemo,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, BorderSubtle)
                ) {
                    Text("샘플 데이터로 위젯 미리보기", color = TextSecondary)
                }
            }
        }

        // 2. Widget Theme, Opacity & Display Preferences
        item {
            SectionCard(title = "위젯 스타일 및 표시 방식") {
                Text("퍼센트 표시 기준", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DisplayMetricMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.displayMetricMode == mode,
                            onClick = { onDisplayMetricChange(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                Text("위젯 배경 테마", color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WidgetTheme.entries.forEach { theme ->
                        FilterChip(
                            selected = settings.widgetTheme == theme,
                            onClick = { onWidgetThemeChange(theme) },
                            label = { Text(theme.label, fontSize = 12.sp) }
                        )
                    }
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("위젯 배경 불투명도", color = TextSecondary, fontSize = 13.sp)
                        Text(
                            text = if (settings.widgetOpacityPercent == 0) "완전 투명 (0%)" else "${settings.widgetOpacityPercent}%",
                            color = GeminiColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = settings.widgetOpacityPercent.toFloat(),
                        onValueChange = { v ->
                            val stepped = ((v / 5f).roundToInt() * 5).coerceIn(0, 100)
                            onWidgetOpacityChange(stepped)
                        },
                        valueRange = 0f..100f,
                        steps = 19
                    )
                }

                HorizontalDivider(color = BorderSubtle)

                ToggleRow(
                    title = "Antigravity 모델 그룹 분리 표시",
                    subtitle = "통합 위젯과 대시보드에서 Gemini와 Claude/GPT의 5시간·주간 한도를 각각 분리해 표시합니다.",
                    checked = settings.splitAntigravityGroups,
                    onCheckedChange = onSplitAntigravityChange
                )

                ToggleRow(
                    title = "2×1 미니 위젯에 리셋 카운트다운 표시",
                    subtitle = "켜면 5h/7d 라벨 자리에 리셋까지 남은 시간(예: 2h, 3d)을 간략히 표시합니다.",
                    checked = settings.compactThreeShowReset,
                    onCheckedChange = onCompactShowResetChange
                )

                // Customizable 3 slots for 2x1 Compact Widget
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CardSurfaceAlt,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "2×1 미니 위젯 3개 슬롯 구성",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        compactSlots.forEachIndexed { idx, selectedTarget ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${idx + 1}번째 줄",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SingleWidgetTarget.entries.forEach { target ->
                                        FilterChip(
                                            selected = selectedTarget == target,
                                            onClick = { onCompactSlotChange(idx, target) },
                                            label = { Text(target.compactLabel, fontSize = 11.sp) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Background Refresh Interval
        item {
            SectionCard(title = "백그라운드 자동 갱신 주기") {
                Text(
                    text = "WorkManager가 설정된 주기마다 한도를 조회하고 위젯과 알림을 갱신합니다. (위젯 탭으로 언제든 수동 새로고침 가능)",
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                val intervals = listOf(15 to "15분", 30 to "30분", 60 to "1시간", 0 to "수동 전용")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    intervals.forEach { (minutes, label) ->
                        FilterChip(
                            selected = settings.refreshIntervalMinutes == minutes,
                            onClick = { onRefreshIntervalChange(minutes) },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }
            }
        }

        // 4. Granular Notifications & Quiet Hours
        item {
            SectionCard(
                title = "한도 알림 설정",
                badgeText = if (hasNotificationPermission) "권한 허용됨" else "권한 필요",
                badgeColor = if (hasNotificationPermission) CodexColor else WarnColor
            ) {
                if (!hasNotificationPermission) {
                    Button(
                        onClick = onRequestNotificationPermission,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = WarnColor)
                    ) {
                        Text("알림 권한 허용하기", color = Color(0xFF1F1202), fontWeight = FontWeight.Bold)
                    }
                }

                // Per-provider filter
                Text("알림 받을 서비스", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProviderId.entries.forEach { pid ->
                        FilterChip(
                            selected = pid in settings.notifyProviders,
                            onClick = { onToggleNotifyProvider(pid) },
                            label = { Text(pid.displayName, fontSize = 12.sp) }
                        )
                    }
                }

                // Per-window filter
                Text("알림 받을 한도 유형", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.notifyFiveHour,
                        onClick = { onNotifyFiveHourChange(!settings.notifyFiveHour) },
                        label = { Text("5시간 한도", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = settings.notifyWeekly,
                        onClick = { onNotifyWeeklyChange(!settings.notifyWeekly) },
                        label = { Text("주간(7일) 한도", fontSize = 12.sp) }
                    )
                }

                HorizontalDivider(color = BorderSubtle)

                ToggleRow(
                    title = "정확한 시각 한도 리셋 완료 알림",
                    subtitle = "리셋 예정 시각에 맞춰 자동 예약 점검 후 100% 복구 즉시 푸시 알림을 보냅니다.",
                    checked = settings.notifyOnReset,
                    onCheckedChange = onNotifyResetChange
                )

                ToggleRow(
                    title = "1단계 주의 임계치 알림",
                    subtitle = "사용량이 설정한 기준(%) 이상에 도달하면 1회 주의 알림을 보냅니다.",
                    checked = settings.notifyOnThreshold,
                    onCheckedChange = onNotifyThresholdChange
                )

                if (settings.notifyOnThreshold) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("주의 임계치 (사용량)", color = TextSecondary, fontSize = 13.sp)
                            Text(
                                text = "${settings.thresholdUsedPercent}% 사용 (남음 ${100 - settings.thresholdUsedPercent}%)",
                                color = WarnColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Slider(
                            value = settings.thresholdUsedPercent.toFloat(),
                            onValueChange = { v ->
                                val stepped = ((v / 5f).roundToInt() * 5).coerceIn(50, 90)
                                onThresholdPercentChange(stepped)
                            },
                            valueRange = 50f..90f,
                            steps = 7
                        )
                    }
                }

                ToggleRow(
                    title = "2단계 긴급 소진 임박 알림",
                    subtitle = "한도가 거의 다 찼을 때 다른 AI 전환을 안내하는 긴급 알림을 보냅니다.",
                    checked = settings.notifyOnCritical,
                    onCheckedChange = onNotifyCriticalChange
                )

                if (settings.notifyOnCritical) {
                    val minCritical = (settings.thresholdUsedPercent + 5).coerceAtMost(99)
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("긴급 임계치 (사용량)", color = TextSecondary, fontSize = 13.sp)
                            Text(
                                text = "${settings.criticalThresholdUsedPercent}% 사용 (남음 ${100 - settings.criticalThresholdUsedPercent}%)",
                                color = DangerColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Slider(
                            value = settings.criticalThresholdUsedPercent.coerceIn(minCritical, 99).toFloat(),
                            onValueChange = { v ->
                                onCriticalThresholdPercentChange(v.roundToInt().coerceIn(minCritical, 99))
                            },
                            valueRange = minCritical.toFloat()..99f
                        )
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                ToggleRow(
                    title = "방해 금지 (조용한 시간대)",
                    subtitle = "설정한 야간 시간대에는 한도 푸시 알림을 보내지 않습니다.",
                    checked = settings.quietHoursEnabled,
                    onCheckedChange = onQuietHoursEnabledChange
                )

                if (settings.quietHoursEnabled) {
                    val presets = listOf(
                        Triple(23, 8, "23:00 ~ 08:00"),
                        Triple(0, 7, "00:00 ~ 07:00"),
                        Triple(22, 7, "22:00 ~ 07:00")
                    )
                    Text(
                        text = "현재 설정: %02d:00 ~ %02d:00".format(settings.quietStartHour, settings.quietEndHour),
                        color = GeminiColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        presets.forEach { (s, e, label) ->
                            FilterChip(
                                selected = settings.quietStartHour == s && settings.quietEndHour == e,
                                onClick = { onQuietHoursRangeChange(s, e) },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onSendTestNotification,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, BorderSubtle)
                ) {
                    Text("테스트 알림 발송", color = TextPrimary)
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = TextMuted, fontSize = 11.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
