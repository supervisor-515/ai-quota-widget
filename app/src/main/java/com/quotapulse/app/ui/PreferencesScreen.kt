package com.quotapulse.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.ui.theme.BorderSubtle
import com.quotapulse.app.ui.theme.CodexColor
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.IndigoColor
import com.quotapulse.app.ui.theme.TextMuted
import com.quotapulse.app.ui.theme.TextPrimary
import com.quotapulse.app.ui.theme.TextSecondary
import com.quotapulse.app.ui.theme.WarnColor
import kotlin.math.roundToInt

@Composable
fun PreferencesScreen(
    settings: AppSettings,
    viveEndsAtMs: Long,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onToggleViveCoding: () -> Unit,
    onAddViveQuickTile: () -> Unit,
    onOpenStandby: () -> Unit = {},
    onDisplayMetricChange: (DisplayMetricMode) -> Unit,
    onSplitAntigravityChange: (Boolean) -> Unit,
    onRefreshIntervalChange: (Int) -> Unit,
    onNotifyResetChange: (Boolean) -> Unit,
    onNotifyThresholdChange: (Boolean) -> Unit,
    onThresholdPercentChange: (Int) -> Unit,
    onSendTestNotification: () -> Unit,
    onPinCompactThreeWidget: () -> Unit,
    onPinCombinedWidget: () -> Unit,
    onPinSingleWidget: () -> Unit,
    onLoadDemo: () -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val viveActive = viveEndsAtMs > nowMs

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
                text = "홈 화면 위젯 레이아웃, Vive 코딩 모드, 백그라운드 동기화, 푸시 알림을 설정합니다.",
                color = TextMuted,
                fontSize = 12.sp
            )
        }

        // 0. Vive 코딩 모드 (2시간 · 1분 갱신 + 빠른 설정창 버튼)
        item {
            val badge = if (viveActive) {
                val remMin = ((viveEndsAtMs - nowMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                "${com.quotapulse.app.service.ViveCodingService.formatRemainingMinutes(remMin)} 남음"
            } else {
                "꺼짐"
            }
            SectionCard(
                title = "⚡ Vive 코딩 모드 (2시간 · 1분 갱신)",
                badgeText = badge,
                badgeColor = if (viveActive) CodexColor else TextMuted
            ) {
                Text(
                    text = "상단 빠른 설정창의 'Vive 코딩' 버튼을 누르면 알림을 띄우고 2시간 동안 1분마다 위젯을 자동 업데이트한 뒤 자동 종료됩니다. 폰을 가로로 거치하고 스탠바이 화면을 열면 3개 한도가 크게 표시됩니다.",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Button(
                    onClick = onToggleViveCoding,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (viveActive) WarnColor else CodexColor
                    )
                ) {
                    Text(
                        text = if (viveActive) "Vive 코딩 모드 중지" else "Vive 코딩 지금 시작 (2시간 · 1분 갱신)",
                        color = Color(0xFF041C14),
                        fontWeight = FontWeight.Bold
                    )
                }
                Button(
                    onClick = onOpenStandby,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = IndigoColor.copy(alpha = 0.16f))
                ) {
                    Text("가로 스탠바이 화면 열기 (GPT · Claude · Gemini)", color = IndigoColor, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onAddViveQuickTile,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, GeminiColor)
                ) {
                    Text("상단 빠른 설정창에 'Vive 코딩' 버튼 추가", color = GeminiColor)
                }
            }
        }

        // 1. Add Home Screen Widgets
        item {
            SectionCard(title = "홈 화면에 위젯 추가") {
                Text(
                    text = "2×1 미니 위젯은 GPT · Claude · Gemini(AGY) 딱 3개만 표시합니다. (왼쪽 이름 탭: 앱 열기 / 오른쪽 게이지 탭: 즉시 새로고침)",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Button(
                    onClick = onPinCompactThreeWidget,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = CodexColor)
                ) {
                    Text("2×1 미니 위젯 추가 (GPT · Claude · Gemini)", color = Color(0xFF041C14), fontWeight = FontWeight.Bold)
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

        // 2. Widget Display Preferences
        item {
            SectionCard(title = "위젯 표시 방식") {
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

                ToggleRow(
                    title = "Antigravity 모델 그룹 분리 표시",
                    subtitle = "통합 위젯과 대시보드에서 Gemini와 Claude/GPT의 5시간·주간 한도를 각각 분리해 표시합니다.",
                    checked = settings.splitAntigravityGroups,
                    onCheckedChange = onSplitAntigravityChange
                )
            }
        }

        // 3. Background Refresh Interval
        item {
            SectionCard(title = "백그라운드 자동 갱신 주기") {
                Text(
                    text = "WorkManager가 설정된 주기마다 한도를 조회하고 위젯과 알림을 갱신합니다. (위젯 우측 상단 버튼으로 언제든 수동 새로고침 가능)",
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                val intervals = listOf(15 to "15분", 30 to "30분", 60 to "1시간", 0 to "수동 전용")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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

        // 4. Notifications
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

                ToggleRow(
                    title = "한도 초기화 완료 알림",
                    subtitle = "5시간 또는 주간 한도가 100%로 초기화되었을 때 푸시 알림을 보냅니다.",
                    checked = settings.notifyOnReset,
                    onCheckedChange = onNotifyResetChange
                )

                ToggleRow(
                    title = "임계치 도달 경고 알림",
                    subtitle = "사용량이 설정한 기준(%) 이상에 도달하면 1회 경고 알림을 보냅니다.",
                    checked = settings.notifyOnThreshold,
                    onCheckedChange = onNotifyThresholdChange
                )

                if (settings.notifyOnThreshold) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("경고 임계치 (사용량 기준)", color = TextSecondary, fontSize = 13.sp)
                            Text(
                                text = "${settings.thresholdUsedPercent}% 사용 (남은 한도 ${100 - settings.thresholdUsedPercent}%)",
                                color = WarnColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Slider(
                            value = settings.thresholdUsedPercent.toFloat(),
                            onValueChange = { v ->
                                val stepped = ((v / 5f).roundToInt() * 5).coerceIn(50, 95)
                                onThresholdPercentChange(stepped)
                            },
                            valueRange = 50f..95f,
                            steps = 8
                        )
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
