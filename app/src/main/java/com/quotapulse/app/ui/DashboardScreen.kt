package com.quotapulse.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.ui.theme.BorderSubtle
import com.quotapulse.app.ui.theme.CardSurface
import com.quotapulse.app.ui.theme.CardSurfaceAlt
import com.quotapulse.app.ui.theme.ClaudeColor
import com.quotapulse.app.ui.theme.CodexColor
import com.quotapulse.app.ui.theme.DangerColor
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.IndigoColor
import com.quotapulse.app.ui.theme.TextMuted
import com.quotapulse.app.ui.theme.TextPrimary
import com.quotapulse.app.ui.theme.TextSecondary
import com.quotapulse.app.ui.theme.WarnColor
import com.quotapulse.app.ui.theme.statusColorFor
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onLoadDemo: () -> Unit,
    onNavigateConnections: () -> Unit,
    onQuickInputAntigravity: () -> Unit
) {
    val allUnconfigured = snapshot.providers.values.all {
        it.status == ProviderStatus.NOT_CONFIGURED && it.windows.isEmpty()
    }
    val nowMs = System.currentTimeMillis()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "QuotaPulse",
                            color = TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        if (snapshot.isDemoData) {
                            Spacer(Modifier.width(8.dp))
                            PillBadge(text = "샘플 미리보기", color = WarnColor)
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val syncedText = if (snapshot.lastSyncedEpochMs > 0L) {
                        "마지막 동기화 ${TimeFormatter.formatClockTime(snapshot.lastSyncedEpochMs)} · ${settings.displayMetricMode.label}"
                    } else {
                        "동기화 대기 중 · ${settings.displayMetricMode.label}"
                    }
                    Text(
                        text = syncedText,
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }

                IconButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(CardSurfaceAlt)
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = GeminiColor
                        )
                    } else {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "새로고침",
                            tint = TextPrimary
                        )
                    }
                }
            }
        }

        // Quick onboarding banner when nothing is configured yet
        if (allUnconfigured) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = CardSurfaceAlt),
                    border = BorderStroke(1.dp, BorderSubtle)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "3개 AI 한도를 홈 화면 위젯으로!",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "연동 탭에서 ChatGPT 브라우저 로그인 / Claude 웹 로그인을 하거나, 샘플 데이터로 위젯 모양을 먼저 미리볼 수 있습니다.",
                            color = TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = onNavigateConnections,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = GeminiColor)
                            ) {
                                Text("연동 시작하기", color = Color(0xFF04131E), fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onLoadDemo,
                                modifier = Modifier.weight(1f),
                                border = BorderStroke(1.dp, BorderSubtle)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("샘플 미리보기", color = TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Card 1: Codex
        item {
            StandardProviderCard(
                quota = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs),
                brandColor = CodexColor,
                mode = settings.displayMetricMode
            )
        }

        // Card 2: Claude Code
        item {
            StandardProviderCard(
                quota = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs),
                brandColor = ClaudeColor,
                mode = settings.displayMetricMode
            )
        }

        // Card 3: Antigravity (agy) with Gemini & Claude/GPT group breakdown + quick update
        item {
            AntigravityProviderCard(
                quota = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs),
                splitGroups = settings.splitAntigravityGroups,
                mode = settings.displayMetricMode,
                onQuickInput = onQuickInputAntigravity
            )
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun StandardProviderCard(
    quota: ProviderQuota,
    brandColor: Color,
    mode: DisplayMetricMode
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ProviderCardHeader(quota = quota, brandColor = brandColor)

            if (quota.windows.isEmpty()) {
                EmptyOrErrorNotice(quota = quota)
            } else {
                val w5h = quota.windowFor(WindowKind.FIVE_HOUR)
                val w7d = quota.windowFor(WindowKind.WEEKLY)
                val extras = quota.windows.filter { it.kind == WindowKind.OTHER }

                if (w5h != null) {
                    QuotaWindowBar(
                        title = "5시간 세션 한도",
                        window = w5h,
                        brandColor = brandColor,
                        mode = mode
                    )
                }
                if (w7d != null) {
                    QuotaWindowBar(
                        title = "주간 (7일) 한도",
                        window = w7d,
                        brandColor = brandColor,
                        mode = mode
                    )
                }
                extras.forEach { extra ->
                    QuotaWindowBar(
                        title = extra.label,
                        window = extra,
                        brandColor = brandColor,
                        mode = mode
                    )
                }
            }

            if (quota.status == ProviderStatus.STALE && !quota.errorMessage.isNullOrBlank()) {
                StaleWarningRow(quota.errorMessage)
            }
        }
    }
}

@Composable
private fun AntigravityProviderCard(
    quota: ProviderQuota,
    splitGroups: Boolean,
    mode: DisplayMetricMode,
    onQuickInput: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ProviderCardHeader(quota = quota, brandColor = GeminiColor)

            if (quota.windows.isEmpty()) {
                EmptyOrErrorNotice(quota = quota)
            } else if (splitGroups) {
                val gemini5h = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")
                val gemini7d = quota.windowFor(WindowKind.WEEKLY, "Gemini")
                val cg5h = quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")
                val cg7d = quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")

                // Group 1: Gemini
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CardSurfaceAlt,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(GeminiColor)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Gemini 모델 그룹",
                                color = GeminiColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        if (gemini5h != null) {
                            QuotaWindowBar("5시간 한도", gemini5h, GeminiColor, mode)
                        }
                        if (gemini7d != null) {
                            QuotaWindowBar("주간 한도", gemini7d, GeminiColor, mode)
                        }
                        if (gemini5h == null && gemini7d == null) {
                            Text("Gemini 한도 데이터 없음", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                }

                // Group 2: Claude / GPT
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CardSurfaceAlt,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(IndigoColor)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Claude / GPT 모델 그룹",
                                color = IndigoColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        if (cg5h != null) {
                            QuotaWindowBar("5시간 한도", cg5h, IndigoColor, mode)
                        }
                        if (cg7d != null) {
                            QuotaWindowBar("주간 한도", cg7d, IndigoColor, mode)
                        }
                        if (cg5h == null && cg7d == null) {
                            Text("Claude/GPT 한도 데이터 없음", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                val w5h = quota.windowFor(WindowKind.FIVE_HOUR)
                val w7d = quota.windowFor(WindowKind.WEEKLY)
                if (w5h != null) {
                    QuotaWindowBar("5시간 한도 (가장 낮은 그룹 기준)", w5h, GeminiColor, mode)
                }
                if (w7d != null) {
                    QuotaWindowBar("주간 한도 (가장 낮은 그룹 기준)", w7d, IndigoColor, mode)
                }
            }

            OutlinedButton(
                onClick = onQuickInput,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, IndigoColor.copy(alpha = 0.6f))
            ) {
                Text("AGY 빠른 업데이트 / /usage 붙여넣기", color = IndigoColor, fontSize = 12.sp)
            }

            if (quota.status == ProviderStatus.STALE && !quota.errorMessage.isNullOrBlank()) {
                StaleWarningRow(quota.errorMessage)
            }
        }
    }
}

@Composable
private fun ProviderCardHeader(quota: ProviderQuota, brandColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(brandColor)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = quota.provider.displayName,
            color = TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
        if (!quota.planLabel.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            PillBadge(text = quota.planLabel, color = brandColor)
        }
        Spacer(Modifier.weight(1f))

        val (statusText, statusColor) = when (quota.status) {
            ProviderStatus.OK -> (quota.sourceUsed ?: "연결됨") to brandColor
            ProviderStatus.STALE -> "캐시됨" to WarnColor
            ProviderStatus.UNAUTHENTICATED -> "재인증 필요" to DangerColor
            ProviderStatus.ERROR -> "오류" to DangerColor
            ProviderStatus.NOT_CONFIGURED -> "미연동" to TextMuted
        }
        PillBadge(text = statusText, color = statusColor)
    }
}

@Composable
private fun QuotaWindowBar(
    title: String,
    window: QuotaWindow,
    brandColor: Color,
    mode: DisplayMetricMode
) {
    val displayPct = window.displayPercent(mode)
    val animatedProgress by animateFloatAsState(
        targetValue = (displayPct / 100.0).toFloat().coerceIn(0f, 1f),
        label = "quota_bar"
    )
    val barColor = statusColorFor(window.clampedUsedPercent, brandColor)
    val countdown = TimeFormatter.formatCountdown(window.resetsAtEpochMs, window.resetText)
    val absTime = TimeFormatter.formatResetAbsolute(window.resetsAtEpochMs)

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            if (countdown.isNotBlank()) {
                val resetLabel = if (absTime.isNotBlank()) "리셋 $countdown ($absTime)" else countdown
                Text(
                    text = resetLabel,
                    color = TextMuted,
                    fontSize = 11.sp
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = "${displayPct.roundToInt()}%",
                color = if (window.clampedUsedPercent >= 75.0) barColor else TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
        }
        LinearProgressIndicator(
            progress = { animatedProgress },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp)),
            color = barColor,
            trackColor = Color(0xFF232E40),
            strokeCap = StrokeCap.Round
        )
    }
}

@Composable
private fun EmptyOrErrorNotice(quota: ProviderQuota) {
    val msg = quota.errorMessage ?: "연동 탭에서 로그인 또는 PC 브릿지를 설정하세요."
    Text(
        text = msg,
        color = if (quota.status == ProviderStatus.ERROR || quota.status == ProviderStatus.UNAUTHENTICATED) {
            WarnColor
        } else {
            TextMuted
        },
        fontSize = 12.sp,
        lineHeight = 18.sp
    )
}

@Composable
private fun StaleWarningRow(message: String) {
    HorizontalDivider(color = BorderSubtle)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            Icons.Default.Warning,
            contentDescription = null,
            tint = WarnColor,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = "최근 캐시 표시 중 · $message",
            color = WarnColor,
            fontSize = 11.sp
        )
    }
}

@Composable
fun PillBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.16f)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
