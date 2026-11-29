package com.quotapulse.app.ui.standby

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.service.ViveCodingService
import com.quotapulse.app.ui.components.QuotaRing
import com.quotapulse.app.ui.theme.ClaudeColor
import com.quotapulse.app.ui.theme.CodexColor
import com.quotapulse.app.ui.theme.DangerColor
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.WarnColor
import com.quotapulse.app.ui.theme.brandGradient
import com.quotapulse.app.ui.theme.statusColorFor
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val StandbyBlack = Color(0xFF000000)
private val TileBg = Color(0xFF0C0E12)
private val TileBorder = Color(0xFF181C24)
private val StandbyTrack = Color(0xFF1A1E27)
private val StandbyTextPrimary = Color(0xFFF7F8FA)
private val StandbyTextMuted = Color(0xFF7A8396)

private data class StandbyPanelData(
    val label: String,
    val sublabel: String?,
    val brand: Color,
    val quota: ProviderQuota,
    val w5h: QuotaWindow?,
    val w7d: QuotaWindow?
)

@Composable
fun StandbyScreen(
    snapshot: QuotaSnapshot,
    mode: DisplayMetricMode,
    viveEndsAtMs: Long,
    onRefresh: () -> Unit,
    onStartVive: () -> Unit,
    onStopVive: () -> Unit,
    onClose: () -> Unit
) {
    // 1-second tick for clock + countdowns
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L - (nowMs % 1_000L))
        }
    }

    var showControls by remember { mutableStateOf(true) }
    var nightMode by rememberSaveable { mutableStateOf(false) }
    var controlsTouchedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(showControls, controlsTouchedAt) {
        if (showControls) {
            delay(4_000L)
            showControls = false
        }
    }

    // Burn-in protection: drift the whole layout by a few dp each minute.
    val minuteIndex = (nowMs / 60_000L).toInt()
    val driftX = listOf(0, 3, 1, -2, -3, 2)[minuteIndex % 6]
    val driftY = listOf(0, -2, 2, 1, -1, 0)[minuteIndex % 6]

    val viveActive = viveEndsAtMs > nowMs
    val codex = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs)
    val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs)
    val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs)

    val panels = listOf(
        StandbyPanelData(
            label = "GPT",
            sublabel = codex.planLabel ?: "Codex",
            brand = CodexColor,
            quota = codex,
            w5h = codex.windowFor(WindowKind.FIVE_HOUR),
            w7d = codex.windowFor(WindowKind.WEEKLY)
        ),
        StandbyPanelData(
            label = "Claude",
            sublabel = claude.planLabel ?: "Claude Code",
            brand = ClaudeColor,
            quota = claude,
            w5h = claude.windowFor(WindowKind.FIVE_HOUR),
            w7d = claude.windowFor(WindowKind.WEEKLY)
        ),
        StandbyPanelData(
            label = "Gemini",
            sublabel = "Antigravity",
            brand = GeminiColor,
            quota = agy,
            w5h = agy.windowFor(WindowKind.FIVE_HOUR, "Gemini") ?: agy.windowFor(WindowKind.FIVE_HOUR),
            w7d = agy.windowFor(WindowKind.WEEKLY, "Gemini") ?: agy.windowFor(WindowKind.WEEKLY)
        )
    )

    val dimAlpha by animateFloatAsState(if (nightMode) 0.55f else 1f, tween(600), label = "dim")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StandbyBlack)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                showControls = !showControls
                controlsTouchedAt = System.currentTimeMillis()
            }
    ) {
        // Content layer (night mode = red monochrome like a bedside StandBy display)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .offset(driftX.dp, driftY.dp)
                .alpha(dimAlpha)
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    if (nightMode) {
                        drawRect(Color(0xFFFF3B30), blendMode = BlendMode.Modulate)
                    }
                }
                .padding(horizontal = 22.dp, vertical = 14.dp)
        ) {
            StandbyTopBar(
                nowMs = nowMs,
                lastSyncedMs = snapshot.lastSyncedEpochMs,
                viveActive = viveActive,
                viveEndsAtMs = viveEndsAtMs
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                panels.forEach { panel ->
                    StandbyPanel(
                        data = panel,
                        mode = mode,
                        nowMs = nowMs,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }

        // Floating controls (auto-hide)
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(400)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 10.dp, end = 18.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE6151820))
                    .border(1.dp, TileBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ControlButton(Icons.Default.Refresh, "새로고침") {
                    controlsTouchedAt = System.currentTimeMillis(); onRefresh()
                }
                ControlButton(
                    Icons.Default.Bolt,
                    if (viveActive) "Vive 중지" else "Vive 시작",
                    tint = if (viveActive) CodexColor else StandbyTextPrimary
                ) {
                    controlsTouchedAt = System.currentTimeMillis()
                    if (viveActive) onStopVive() else onStartVive()
                }
                ControlButton(
                    if (nightMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                    if (nightMode) "주간 모드" else "야간 모드"
                ) {
                    controlsTouchedAt = System.currentTimeMillis(); nightMode = !nightMode
                }
                ControlButton(Icons.Default.Close, "닫기", onClick = onClose)
            }
        }
    }
}

@Composable
private fun StandbyTopBar(
    nowMs: Long,
    lastSyncedMs: Long,
    viveActive: Boolean,
    viveEndsAtMs: Long
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = TimeFormatter.formatClockTime(nowMs),
            color = StandbyTextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.3).sp
        )
        Spacer(Modifier.width(14.dp))

        if (viveActive) {
            val remMin = ((viveEndsAtMs - nowMs + 59_999L) / 60_000L).coerceAtLeast(1L)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(CodexColor.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Bolt, contentDescription = null, tint = CodexColor, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Vive · ${ViveCodingService.formatRemainingMinutes(remMin)} 남음",
                    color = CodexColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else {
            Text(text = "Vive 꺼짐", color = StandbyTextMuted, fontSize = 12.sp)
        }

        Spacer(Modifier.weight(1f))
        Text(
            text = if (lastSyncedMs > 0L) "${TimeFormatter.formatClockTime(lastSyncedMs)} 동기화" else "동기화 대기",
            color = StandbyTextMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun StandbyPanel(
    data: StandbyPanelData,
    mode: DisplayMetricMode,
    nowMs: Long,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(30.dp)
    val w5h = data.w5h
    val ringColor = w5h?.let { statusColorFor(it.clampedUsedPercent, data.brand) } ?: data.brand

    BoxWithConstraints(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    0f to data.brand.copy(alpha = 0.07f),
                    0.5f to TileBg,
                    1f to TileBg
                )
            )
            .border(1.dp, TileBorder, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        val ringSize = minOf(maxWidth * 0.80f, maxHeight * 0.62f)
        val pctFont = (ringSize.value * 0.30f).sp
        val ringStroke = (ringSize.value * 0.075f).dp

        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Label row
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(data.brand))
                Spacer(Modifier.width(7.dp))
                Text(
                    text = data.label,
                    color = StandbyTextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = data.sublabel.orEmpty(),
                    color = StandbyTextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                StatusDot(data.quota.status)
            }

            Spacer(Modifier.weight(1f))

            // Big ring
            QuotaRing(
                progress = w5h?.let { (it.displayPercent(mode) / 100.0).toFloat() },
                color = ringColor,
                strokeWidth = ringStroke,
                trackColor = StandbyTrack,
                modifier = Modifier.size(ringSize)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = w5h?.let { "${it.displayPercent(mode).roundToInt()}" } ?: "--",
                            color = StandbyTextPrimary,
                            fontSize = pctFont,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-1.5).sp,
                            lineHeight = pctFont
                        )
                        if (w5h != null) {
                            Text(
                                text = "%",
                                color = StandbyTextMuted,
                                fontSize = (pctFont.value * 0.36f).sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(bottom = (ringSize.value * 0.04f).dp)
                            )
                        }
                    }
                    val countdown = w5h?.let {
                        TimeFormatter.formatCountdown(it.resetsAtEpochMs, it.resetText, nowMs)
                    }.orEmpty()
                    Text(
                        text = if (countdown.isNotBlank()) "5h · ↻ $countdown" else "5시간",
                        color = StandbyTextMuted,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            // Weekly mini bar
            WeeklyStrip(window = data.w7d, brand = data.brand, mode = mode, nowMs = nowMs)
        }
    }
}

@Composable
private fun WeeklyStrip(window: QuotaWindow?, brand: Color, mode: DisplayMetricMode, nowMs: Long) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "주간", color = StandbyTextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            val cd = window?.let { TimeFormatter.formatCountdown(it.resetsAtEpochMs, it.resetText, nowMs) }.orEmpty()
            val abs = window?.let { TimeFormatter.formatResetAbsolute(it.resetsAtEpochMs) }.orEmpty()
            if (cd.isNotBlank()) {
                Text(
                    text = if (abs.isNotBlank()) "↻ $cd ($abs)" else "↻ $cd",
                    color = StandbyTextMuted.copy(alpha = 0.75f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = window?.let { "${it.displayPercent(mode).roundToInt()}%" } ?: "--",
                color = StandbyTextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        val progress by animateFloatAsState(
            targetValue = window?.let { (it.displayPercent(mode) / 100.0).toFloat().coerceIn(0f, 1f) } ?: 0f,
            animationSpec = tween(800),
            label = "weekly"
        )
        val barColor = window?.let { statusColorFor(it.clampedUsedPercent, brand) } ?: brand
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(StandbyTrack)
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress)
                    .clip(RoundedCornerShape(999.dp))
                    .background(brandGradient(barColor))
            )
        }
    }
}

@Composable
private fun StatusDot(status: ProviderStatus) {
    val color = when (status) {
        ProviderStatus.OK -> CodexColor
        ProviderStatus.STALE -> WarnColor
        ProviderStatus.UNAUTHENTICATED, ProviderStatus.ERROR -> DangerColor
        ProviderStatus.NOT_CONFIGURED -> StandbyTextMuted
    }
    Box(Modifier.size(6.dp).clip(CircleShape).background(color.copy(alpha = 0.9f)))
}

@Composable
private fun ControlButton(
    icon: ImageVector,
    description: String,
    tint: Color = StandbyTextPrimary,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
    }
}
