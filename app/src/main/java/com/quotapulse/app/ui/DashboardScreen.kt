package com.quotapulse.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.quotapulse.app.ui.components.QuotaRing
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
import com.quotapulse.app.ui.theme.TrackColor
import com.quotapulse.app.ui.theme.WarnColor
import com.quotapulse.app.ui.theme.brandGradient
import com.quotapulse.app.ui.theme.cardGlow
import com.quotapulse.app.ui.theme.statusColorFor
import kotlin.math.roundToInt

private val CardShape = RoundedCornerShape(24.dp)

@Composable
fun DashboardScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onLoadDemo: () -> Unit,
    onNavigateConnections: () -> Unit,
    onQuickInputAntigravity: () -> Unit,
    viveActive: Boolean = false,
    viveRemainingLabel: String? = null,
    onOpenStandby: () -> Unit = {}
) {
    val allUnconfigured = snapshot.providers.values.all {
        it.status == ProviderStatus.NOT_CONFIGURED && it.windows.isEmpty()
    }
    val nowMs = System.currentTimeMillis()
    val codex = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs)
    val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs)
    val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ── Header ────────────────────────────────────────────────────────────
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
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.6).sp
                        )
                        if (snapshot.isDemoData) {
                            Spacer(Modifier.width(8.dp))
                            PillBadge(text = "샘플", color = WarnColor)
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val synced = snapshot.lastSyncedEpochMs > 0L
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (synced) CodexColor else TextMuted)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (synced) {
                                "${TimeFormatter.formatClockTime(snapshot.lastSyncedEpochMs)} 동기화 · ${settings.displayMetricMode.label}"
                            } else {
                                "동기화 대기 중 · ${settings.displayMetricMode.label}"
                            },
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                IconButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(CardSurfaceAlt)
                        .border(1.dp, BorderSubtle, CircleShape)
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = GeminiColor
                        )
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "새로고침", tint = TextPrimary)
                    }
                }
            }
        }

        // ── Hero: 3 rings at a glance ─────────────────────────────────────────
        item {
            HeroOverviewCard(
                codex = codex,
                claude = claude,
                agy = agy,
                mode = settings.displayMetricMode,
                viveActive = viveActive,
                viveRemainingLabel = viveRemainingLabel,
                onOpenStandby = onOpenStandby
            )
        }

        if (allUnconfigured) {
            item {
                OnboardingCard(onNavigateConnections = onNavigateConnections, onLoadDemo = onLoadDemo)
            }
        }

        item { SectionLabel("서비스별 상세") }

        item { StandardProviderCard(quota = codex, brandColor = CodexColor, mode = settings.displayMetricMode) }
        item { StandardProviderCard(quota = claude, brandColor = ClaudeColor, mode = settings.displayMetricMode) }
        item {
            AntigravityProviderCard(
                quota = agy,
                splitGroups = settings.splitAntigravityGroups,
                mode = settings.displayMetricMode,
                onQuickInput = onQuickInputAntigravity
            )
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Hero
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun HeroOverviewCard(
    codex: ProviderQuota,
    claude: ProviderQuota,
    agy: ProviderQuota,
    mode: DisplayMetricMode,
    viveActive: Boolean,
    viveRemainingLabel: String?,
    onOpenStandby: () -> Unit
) {
    val gemini5h = agy.windowFor(WindowKind.FIVE_HOUR, "Gemini") ?: agy.windowFor(WindowKind.FIVE_HOUR)
    val gemini7d = agy.windowFor(WindowKind.WEEKLY, "Gemini") ?: agy.windowFor(WindowKind.WEEKLY)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF131A26), Color(0xFF0E1219), Color(0xFF151325))
                )
            )
            .border(1.dp, BorderSubtle, CardShape)
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "5시간 세션 한도",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(text = "바깥 5h · 안쪽 주간", color = TextMuted, fontSize = 11.sp)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                HeroRing("GPT", codex.windowFor(WindowKind.FIVE_HOUR), codex.windowFor(WindowKind.WEEKLY), CodexColor, mode, Modifier.weight(1f))
                HeroRing("Claude", claude.windowFor(WindowKind.FIVE_HOUR), claude.windowFor(WindowKind.WEEKLY), ClaudeColor, mode, Modifier.weight(1f))
                HeroRing("Gemini", gemini5h, gemini7d, GeminiColor, mode, Modifier.weight(1f))
            }

            StandbyLaunchStrip(viveActive = viveActive, remainingLabel = viveRemainingLabel, onClick = onOpenStandby)
        }
    }
}

@Composable
private fun HeroRing(
    label: String,
    w5h: QuotaWindow?,
    w7d: QuotaWindow?,
    brandColor: Color,
    mode: DisplayMetricMode,
    modifier: Modifier = Modifier
) {
    val ringColor = w5h?.let { statusColorFor(it.clampedUsedPercent, brandColor) } ?: brandColor
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        QuotaRing(
            progress = w5h?.let { (it.displayPercent(mode) / 100.0).toFloat() },
            innerProgress = w7d?.let { (it.displayPercent(mode) / 100.0).toFloat() },
            color = ringColor,
            innerColor = brandColor.copy(alpha = 0.75f),
            strokeWidth = 8.dp,
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .aspectRatio(1f)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = w5h?.let { "${it.displayPercent(mode).roundToInt()}" } ?: "--",
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(text = "%", color = TextMuted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(brandColor))
            Spacer(Modifier.width(5.dp))
            Text(text = label, color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        val cd5h = w5h?.let { TimeFormatter.formatCountdown(it.resetsAtEpochMs, it.resetText) }.orEmpty()
        val cd7d = w7d?.let { TimeFormatter.formatCountdown(it.resetsAtEpochMs, it.resetText) }.orEmpty()
        val ringFooter = when {
            cd5h.isNotBlank() -> "↻ $cd5h"
            cd7d.isNotBlank() -> "7d ↻ $cd7d"
            else -> " "
        }
        Text(
            text = ringFooter,
            color = TextMuted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StandbyLaunchStrip(viveActive: Boolean, remainingLabel: String?, onClick: () -> Unit) {
    val accent = if (viveActive) CodexColor else IndigoColor
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(accent.copy(alpha = 0.10f))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (viveActive) Icons.Default.Bolt else Icons.Default.ScreenRotation,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = if (viveActive) "Vive 코딩 중 · 스탠바이 화면 열기" else "가로 스탠바이 모드",
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (viveActive && remainingLabel != null) {
                    "$remainingLabel 남음 · 폰을 가로로 거치해 3개 한도를 크게 확인하세요"
                } else {
                    "폰을 가로로 거치해 GPT · Claude · Gemini 한도와 초기화 시간을 크게 보기"
                },
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun OnboardingCard(onNavigateConnections: () -> Unit, onLoadDemo: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(cardGlow(GeminiColor))
            .border(1.dp, GeminiColor.copy(alpha = 0.25f), CardShape)
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("3개 AI 한도를 한눈에", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                text = "연동 탭에서 ChatGPT · Claude · Antigravity 계정을 연결하면 5시간·주간 한도와 초기화 시간을 실시간으로 확인하고 홈 위젯에 띄울 수 있습니다.",
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onNavigateConnections,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GeminiColor)
                ) {
                    Text("연동 시작하기", color = Color(0xFF04131E), fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onLoadDemo,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, BorderSubtle)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp), tint = TextPrimary)
                    Spacer(Modifier.width(4.dp))
                    Text("샘플 미리보기", color = TextPrimary)
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = TextMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.4.sp,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp)
    )
}

// ═════════════════════════════════════════════════════════════════════════════
// Provider cards
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun ProviderCardShell(brandColor: Color, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(cardGlow(brandColor))
            .border(1.dp, BorderSubtle, CardShape)
    ) {
        // Thin brand accent line on top edge
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, brandColor.copy(alpha = 0.7f), Color.Transparent)
                    )
                )
        )
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun StandardProviderCard(
    quota: ProviderQuota,
    brandColor: Color,
    mode: DisplayMetricMode
) {
    ProviderCardShell(brandColor) {
        ProviderCardHeader(quota = quota, brandColor = brandColor)

        if (quota.windows.isEmpty()) {
            EmptyOrErrorNotice(quota = quota)
        } else {
            quota.windowFor(WindowKind.FIVE_HOUR)?.let {
                QuotaWindowBar("5시간 세션", it, brandColor, mode)
            }
            quota.windowFor(WindowKind.WEEKLY)?.let {
                QuotaWindowBar("주간 (7일)", it, brandColor, mode)
            }
            quota.windows.filter { it.kind == WindowKind.OTHER }.forEach { extra ->
                QuotaWindowBar(extra.label, extra, brandColor, mode)
            }
        }

        if (quota.status == ProviderStatus.STALE && !quota.errorMessage.isNullOrBlank()) {
            StaleWarningRow(quota.errorMessage)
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
    ProviderCardShell(GeminiColor) {
        ProviderCardHeader(quota = quota, brandColor = GeminiColor)

        if (quota.windows.isEmpty()) {
            EmptyOrErrorNotice(quota = quota)
        } else if (splitGroups) {
            ModelGroupPanel(
                title = "Gemini",
                color = GeminiColor,
                w5h = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini"),
                w7d = quota.windowFor(WindowKind.WEEKLY, "Gemini"),
                mode = mode
            )
            ModelGroupPanel(
                title = "Claude / GPT",
                color = IndigoColor,
                w5h = quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT"),
                w7d = quota.windowFor(WindowKind.WEEKLY, "Claude/GPT"),
                mode = mode
            )
        } else {
            quota.windowFor(WindowKind.FIVE_HOUR)?.let {
                QuotaWindowBar("5시간 (최저 그룹 기준)", it, GeminiColor, mode)
            }
            quota.windowFor(WindowKind.WEEKLY)?.let {
                QuotaWindowBar("주간 (최저 그룹 기준)", it, IndigoColor, mode)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(IndigoColor.copy(alpha = 0.08f))
                .border(1.dp, IndigoColor.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                .clickable(onClick = onQuickInput)
                .padding(vertical = 11.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("수동 입력 · Models 텍스트 붙여넣기", color = IndigoColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }

        if (quota.status == ProviderStatus.STALE && !quota.errorMessage.isNullOrBlank()) {
            StaleWarningRow(quota.errorMessage)
        }
    }
}

@Composable
private fun ModelGroupPanel(
    title: String,
    color: Color,
    w5h: QuotaWindow?,
    w7d: QuotaWindow?,
    mode: DisplayMetricMode
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurfaceAlt.copy(alpha = 0.7f))
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(brandGradient(color))
        )
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(text = "$title 모델 그룹", color = color, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            w5h?.let { QuotaWindowBar("5시간 세션", it, color, mode) }
            w7d?.let { QuotaWindowBar("주간 (7일)", it, color, mode) }
            if (w5h == null && w7d == null) {
                Text("$title 한도 데이터 없음", color = TextMuted, fontSize = 12.sp)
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
        // Monogram avatar
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(brandColor.copy(alpha = 0.14f))
                .border(1.dp, brandColor.copy(alpha = 0.3f), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = quota.provider.shortName.take(1),
                color = brandColor,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = quota.provider.displayName,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp
            )
            if (!quota.planLabel.isNullOrBlank()) {
                Text(text = quota.planLabel, color = TextMuted, fontSize = 11.sp)
            }
        }

        val sourceLabel = when (quota.sourceUsed) {
            "oauth" -> "OAuth"
            "web-cookie", "agy-web" -> "웹 연동"
            "manual" -> "수동 입력"
            "demo" -> "샘플"
            else -> "연동됨"
        }
        val (statusText, statusColor) = when (quota.status) {
            ProviderStatus.OK -> sourceLabel to brandColor
            ProviderStatus.STALE -> "캐시됨" to WarnColor
            ProviderStatus.UNAUTHENTICATED -> "재로그인 필요" to DangerColor
            ProviderStatus.ERROR -> "오류" to DangerColor
            ProviderStatus.NOT_CONFIGURED -> "미연동" to TextMuted
        }
        PillBadge(text = statusText, color = statusColor, withDot = true)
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
        animationSpec = tween(800),
        label = "quota_bar"
    )
    val barColor = statusColorFor(window.clampedUsedPercent, brandColor)
    val countdown = TimeFormatter.formatCountdown(window.resetsAtEpochMs, window.resetText)
    val absTime = TimeFormatter.formatResetAbsolute(window.resetsAtEpochMs)
    val resetCaption = when {
        countdown.isNotBlank() && absTime.isNotBlank() -> {
            if (countdown.contains("리셋") || countdown.contains("초기화")) {
                "↻ $countdown · $absTime"
            } else {
                "↻ $countdown 후 초기화 ($absTime)"
            }
        }
        countdown.isNotBlank() -> "↻ $countdown"
        window.clampedUsedPercent <= 0.0 -> "미사용 · 첫 사용 시 초기화 타이머 시작"
        else -> ""
    }

    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(Modifier.weight(1f)) {
                Text(text = title, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (resetCaption.isNotBlank()) {
                    Text(
                        text = resetCaption,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "${displayPct.roundToInt()}",
                    color = if (window.clampedUsedPercent >= 75.0) barColor else TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = "%",
                    color = TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 1.dp, bottom = 3.dp)
                )
            }
        }
        // Gradient bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(TrackColor)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animatedProgress)
                    .clip(RoundedCornerShape(999.dp))
                    .background(brandGradient(barColor))
            )
        }
    }
}

@Composable
private fun EmptyOrErrorNotice(quota: ProviderQuota) {
    val isError = quota.status == ProviderStatus.ERROR || quota.status == ProviderStatus.UNAUTHENTICATED
    val msg = quota.errorMessage ?: "연동 탭에서 계정을 연결해 주세요."
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isError) WarnColor.copy(alpha = 0.08f) else CardSurfaceAlt.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = msg,
            color = if (isError) WarnColor else TextMuted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            modifier = Modifier.padding(12.dp)
        )
    }
}

@Composable
private fun StaleWarningRow(message: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(WarnColor.copy(alpha = 0.08f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = WarnColor, modifier = Modifier.size(14.dp))
        Text(text = "최근 캐시 표시 중 · $message", color = WarnColor, fontSize = 11.sp)
    }
}

@Composable
fun PillBadge(text: String, color: Color, withDot: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.13f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.22f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (withDot) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(5.dp))
            }
            Text(text = text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
