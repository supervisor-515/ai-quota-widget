package com.quotapulse.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TipsAndUpdates
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.PaceLevel
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderRecommendation
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaAnalytics
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.service.ViveCodingService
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
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    snapshot: QuotaSnapshot,
    settings: AppSettings,
    history: Map<String, List<QuotaHistoryPoint>>,
    viveEndsAtMs: Long,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onToggleVibeCoding: () -> Unit,
    onLoadDemo: () -> Unit,
    onNavigateConnections: () -> Unit,
    onQuickInputAntigravity: () -> Unit
) {
    // Live 30s ticker so reset countdowns and Vibe Coding remaining time update automatically
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(snapshot.lastSyncedEpochMs, viveEndsAtMs) {
        nowMs = System.currentTimeMillis()
    }

    val allUnconfigured = snapshot.providers.values.all {
        it.status == ProviderStatus.NOT_CONFIGURED && it.windows.isEmpty()
    }
    val vibeActive = viveEndsAtMs > nowMs
    val recommendation = remember(snapshot, nowMs) {
        QuotaAnalytics.recommendBestProvider(snapshot, nowMs)
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header bar with quick Vibe Coding toggle chip + refresh button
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

                    // Compact Vibe Coding status/toggle pill right on Dashboard
                    val vibeLabel = if (vibeActive) {
                        val remMin = max(1L, (viveEndsAtMs - nowMs + 59_999L) / 60_000L)
                        "Vibe ${ViveCodingService.formatRemainingMinutes(remMin)}"
                    } else {
                        "Vibe"
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (vibeActive) CodexColor.copy(alpha = 0.2f) else CardSurfaceAlt,
                        border = BorderStroke(1.dp, if (vibeActive) CodexColor else BorderSubtle),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onToggleVibeCoding)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.Bolt,
                                contentDescription = "Vibe 코딩 토글",
                                tint = if (vibeActive) CodexColor else TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = vibeLabel,
                                color = if (vibeActive) CodexColor else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    IconButton(
                        onClick = onRefresh,
                        enabled = !isRefreshing,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(CardSurfaceAlt)
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = GeminiColor
                            )
                        } else {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "새로고침",
                                tint = TextPrimary,
                                modifier = Modifier.size(20.dp)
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
                                text = "연동 탭에서 ChatGPT 브라우저 로그인 / Claude 웹 로그인 / Antigravity 웹 로그인을 하거나, 샘플 데이터로 위젯과 추이 그래프를 먼저 미리볼 수 있습니다.",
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

            // Smart "Best Available AI Right Now" recommendation banner
            if (recommendation != null) {
                item {
                    RecommendationBanner(recommendation)
                }
            }

            // Card 1: Codex
            item {
                StandardProviderCard(
                    quota = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs),
                    history = history,
                    brandColor = CodexColor,
                    mode = settings.displayMetricMode,
                    nowMs = nowMs
                )
            }

            // Card 2: Claude Code
            item {
                StandardProviderCard(
                    quota = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs),
                    history = history,
                    brandColor = ClaudeColor,
                    mode = settings.displayMetricMode,
                    nowMs = nowMs
                )
            }

            // Card 3: Antigravity (agy) with Gemini & Claude/GPT group breakdown + quick update
            item {
                AntigravityProviderCard(
                    quota = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs),
                    history = history,
                    splitGroups = settings.splitAntigravityGroups,
                    mode = settings.displayMetricMode,
                    nowMs = nowMs,
                    onQuickInput = onQuickInputAntigravity
                )
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun RecommendationBanner(rec: ProviderRecommendation) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CardSurfaceAlt,
        border = BorderStroke(1.dp, BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                Icons.Default.TipsAndUpdates,
                contentDescription = null,
                tint = GeminiColor,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = rec.summaryLine,
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (!rec.soonestResetHint.isNullOrBlank()) {
                    Text(
                        text = rec.soonestResetHint,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun StandardProviderCard(
    quota: ProviderQuota,
    history: Map<String, List<QuotaHistoryPoint>>,
    brandColor: Color,
    mode: DisplayMetricMode,
    nowMs: Long
) {
    var showChart by remember { mutableStateOf(false) }

    val w5h = quota.windowFor(WindowKind.FIVE_HOUR)
    val w7d = quota.windowFor(WindowKind.WEEKLY)
    val extras = quota.windows.filter { it.kind == WindowKind.OTHER }

    val hist5h = w5h?.let { history[QuotaAnalytics.historyKey(quota.provider, it.id)] }.orEmpty()
    val hist7d = w7d?.let { history[QuotaAnalytics.historyKey(quota.provider, it.id)] }.orEmpty()
    val hasHistory = hist5h.size >= 2 || hist7d.size >= 2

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
                if (w5h != null) {
                    QuotaWindowBar(
                        title = "5시간 세션 한도",
                        window = w5h,
                        windowHistory = hist5h,
                        brandColor = brandColor,
                        mode = mode,
                        nowMs = nowMs
                    )
                }
                if (w7d != null) {
                    QuotaWindowBar(
                        title = "주간 (7일) 한도",
                        window = w7d,
                        windowHistory = hist7d,
                        brandColor = brandColor,
                        mode = mode,
                        nowMs = nowMs
                    )
                }
                extras.forEach { extra ->
                    QuotaWindowBar(
                        title = extra.label,
                        window = extra,
                        windowHistory = emptyList(),
                        brandColor = brandColor,
                        mode = mode,
                        nowMs = nowMs
                    )
                }

                if (hasHistory) {
                    HistoryExpandToggle(expanded = showChart, onToggle = { showChart = !showChart })
                    AnimatedVisibility(visible = showChart) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (hist5h.size >= 2) {
                                UsageSparklineCard(
                                    title = "5시간 사용률 추이 (최근 ${hist5h.size}회)",
                                    points = hist5h,
                                    lineColor = brandColor,
                                    mode = mode
                                )
                            }
                            if (hist7d.size >= 2) {
                                UsageSparklineCard(
                                    title = "주간 사용률 추이 (최근 ${hist7d.size}회)",
                                    points = hist7d,
                                    lineColor = brandColor.copy(alpha = 0.85f),
                                    mode = mode
                                )
                            }
                        }
                    }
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
    history: Map<String, List<QuotaHistoryPoint>>,
    splitGroups: Boolean,
    mode: DisplayMetricMode,
    nowMs: Long,
    onQuickInput: () -> Unit
) {
    var showChart by remember { mutableStateOf(false) }

    val gemini5h = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")
    val gemini7d = quota.windowFor(WindowKind.WEEKLY, "Gemini")
    val cg5h = quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")
    val cg7d = quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")

    val histGem5h = gemini5h?.let { history[QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, it.id)] }.orEmpty()
    val histCg5h = cg5h?.let { history[QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, it.id)] }.orEmpty()
    val hasHistory = histGem5h.size >= 2 || histCg5h.size >= 2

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
                            QuotaWindowBar("5시간 한도", gemini5h, histGem5h, GeminiColor, mode, nowMs)
                        }
                        if (gemini7d != null) {
                            val h7 = history[QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, gemini7d.id)].orEmpty()
                            QuotaWindowBar("주간 한도", gemini7d, h7, GeminiColor, mode, nowMs)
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
                            QuotaWindowBar("5시간 한도", cg5h, histCg5h, IndigoColor, mode, nowMs)
                        }
                        if (cg7d != null) {
                            val h7 = history[QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, cg7d.id)].orEmpty()
                            QuotaWindowBar("주간 한도", cg7d, h7, IndigoColor, mode, nowMs)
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
                    val h5 = history[QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, w5h.id)].orEmpty()
                    QuotaWindowBar("5시간 한도 (가장 낮은 그룹 기준)", w5h, h5, GeminiColor, mode, nowMs)
                }
                if (w7d != null) {
                    val h7 = history[QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, w7d.id)].orEmpty()
                    QuotaWindowBar("주간 한도 (가장 낮은 그룹 기준)", w7d, h7, IndigoColor, mode, nowMs)
                }
            }

            if (hasHistory) {
                HistoryExpandToggle(expanded = showChart, onToggle = { showChart = !showChart })
                AnimatedVisibility(visible = showChart) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (histGem5h.size >= 2) {
                            UsageSparklineCard(
                                title = "Gemini 5h 추이 (최근 ${histGem5h.size}회)",
                                points = histGem5h,
                                lineColor = GeminiColor,
                                mode = mode
                            )
                        }
                        if (histCg5h.size >= 2) {
                            UsageSparklineCard(
                                title = "Claude/GPT 5h 추이 (최근 ${histCg5h.size}회)",
                                points = histCg5h,
                                lineColor = IndigoColor,
                                mode = mode
                            )
                        }
                    }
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
private fun HistoryExpandToggle(expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End
    ) {
        Text(
            text = if (expanded) "사용량 추이 접기" else "사용량 추이 그래프 보기",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun UsageSparklineCard(
    title: String,
    points: List<QuotaHistoryPoint>,
    lineColor: Color,
    mode: DisplayMetricMode
) {
    val displayValues = points.map { pt ->
        val used = pt.usedPercent.coerceIn(0.0, 100.0)
        if (mode == DisplayMetricMode.REMAINING) (100.0 - used) else used
    }
    val startLabel = TimeFormatter.formatClockTime(points.first().epochMs)
    val endLabel = TimeFormatter.formatClockTime(points.last().epochMs)
    val minPct = displayValues.minOrNull()?.roundToInt() ?: 0
    val maxPct = displayValues.maxOrNull()?.roundToInt() ?: 100

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF0F1623),
        border = BorderStroke(1.dp, BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("${minPct}% ~ ${maxPct}%", color = TextMuted, fontSize = 10.sp)
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            ) {
                val w = size.width
                val h = size.height
                val topPad = 4.dp.toPx()
                val bottomPad = 4.dp.toPx()
                val usableH = (h - topPad - bottomPad).coerceAtLeast(1f)

                // Subtle 50% grid line
                val midY = topPad + usableH * 0.5f
                drawLine(
                    color = BorderSubtle.copy(alpha = 0.55f),
                    start = Offset(0f, midY),
                    end = Offset(w, midY),
                    strokeWidth = 1.dp.toPx()
                )

                val minTime = points.first().epochMs
                val spanTime = (points.last().epochMs - minTime).coerceAtLeast(1L)

                val coords = points.mapIndexed { idx, pt ->
                    val x = if (points.size == 1) w else {
                        ((pt.epochMs - minTime).toFloat() / spanTime.toFloat()).coerceIn(0f, 1f) * w
                    }
                    val v = displayValues[idx].toFloat().coerceIn(0f, 100f) / 100f
                    val y = topPad + usableH * (1f - v)
                    Offset(x, y)
                }

                val strokePath = Path().apply {
                    coords.forEachIndexed { idx, p ->
                        if (idx == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                    }
                }
                val fillPath = Path().apply {
                    addPath(strokePath)
                    lineTo(coords.last().x, h)
                    lineTo(coords.first().x, h)
                    close()
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.28f), Color.Transparent)
                    )
                )
                drawPath(
                    path = strokePath,
                    color = lineColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
                drawCircle(
                    color = lineColor,
                    radius = 3.dp.toPx(),
                    center = coords.last()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(startLabel, color = TextMuted, fontSize = 10.sp)
                Text(endLabel, color = TextMuted, fontSize = 10.sp)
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
    windowHistory: List<QuotaHistoryPoint>,
    brandColor: Color,
    mode: DisplayMetricMode,
    nowMs: Long
) {
    val displayPct = window.displayPercent(mode)
    val animatedProgress by animateFloatAsState(
        targetValue = (displayPct / 100.0).toFloat().coerceIn(0f, 1f),
        label = "quota_bar"
    )
    val barColor = statusColorFor(window.clampedUsedPercent, brandColor)
    val countdown = TimeFormatter.formatCountdown(window.resetsAtEpochMs, window.resetText, nowMs)
    val absTime = TimeFormatter.formatResetAbsolute(window.resetsAtEpochMs)
    val pace = remember(window, windowHistory, nowMs) {
        QuotaAnalytics.evaluateWindowPace(window, windowHistory, nowMs)
    }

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
            if (pace != null && window.clampedUsedPercent >= 5.0) {
                val paceColor = when (pace.paceLevel) {
                    PaceLevel.RELAXED -> CodexColor
                    PaceLevel.ON_TRACK -> TextMuted
                    PaceLevel.FAST -> WarnColor
                    PaceLevel.CRITICAL -> DangerColor
                }
                PillBadge(text = pace.paceLevel.label, color = paceColor)
                Spacer(Modifier.width(6.dp))
            }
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

        // Progress bar + vertical elapsed-time pace marker
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp),
            contentAlignment = Alignment.Center
        ) {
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
            if (pace != null && pace.elapsedPercent in 2.0..98.0) {
                val markerFrac = pace.markerFraction(mode)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val x = (size.width * markerFrac).coerceIn(2f, size.width - 2f)
                    drawLine(
                        color = Color.White.copy(alpha = 0.85f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        val etaText = pace?.formatBurnEta()
        if (!etaText.isNullOrBlank()) {
            Text(
                text = "⏱ $etaText",
                color = if (pace.paceLevel == PaceLevel.CRITICAL) DangerColor else WarnColor,
                fontSize = 11.sp
            )
        }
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
