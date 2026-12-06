package com.quotapulse.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.UsageEta
import com.quotapulse.app.data.model.staleSinceMs
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.rotate
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.DotFont
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.InkLine
import com.quotapulse.app.ui.theme.InkTrack
import com.quotapulse.app.ui.theme.MonoFont
import com.quotapulse.app.ui.theme.Paper
import com.quotapulse.app.ui.theme.PaperText
import kotlin.math.floor
import kotlin.math.roundToInt

// ═════════════════════════════════════════════════════════════════════════════
// Data helpers
// ═════════════════════════════════════════════════════════════════════════════

/** One row of quota data as shown across app, standby and widgets. */
data class QuotaEntry(
    val label: String,
    val shortLabel: String,
    val quota: ProviderQuota,
    val w5h: QuotaWindow?,
    val w7d: QuotaWindow?
)

/** Usage-time based depletion forecast for this row (see QuotaAnalytics.usageEta). */
fun QuotaEntry.usageEta(history: Map<String, List<QuotaHistoryPoint>>, nowMs: Long = System.currentTimeMillis()): UsageEta? =
    com.quotapulse.app.data.model.QuotaAnalytics.usageEta(quota.provider, w5h, w7d, history, nowMs)

/** When this row's data is old or from a failed refresh: the time it was fetched, else null. */
fun QuotaEntry.staleSinceMs(settings: AppSettings, nowMs: Long = System.currentTimeMillis()): Long? =
    quota.staleSinceMs(nowMs, settings.refreshIntervalMinutes)

fun quotaEntries(snapshot: QuotaSnapshot, split: Boolean, nowMs: Long = System.currentTimeMillis()): List<QuotaEntry> {
    val gpt = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs)
    val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs)
    val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs)
    val base = listOf(
        QuotaEntry("GPT CODEX", "GPT", gpt, gpt.windowFor(WindowKind.FIVE_HOUR), gpt.windowFor(WindowKind.WEEKLY)),
        QuotaEntry("CLAUDE CODE", "CLAUDE", claude, claude.windowFor(WindowKind.FIVE_HOUR), claude.windowFor(WindowKind.WEEKLY))
    )
    val agyRows = if (split) {
        listOf(
            QuotaEntry("AGY GEMINI", "GEMINI", agy, agy.windowFor(WindowKind.FIVE_HOUR, "Gemini"), agy.windowFor(WindowKind.WEEKLY, "Gemini")),
            QuotaEntry("AGY CLAUDE/GPT", "AGY C/GPT", agy, agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT"), agy.windowFor(WindowKind.WEEKLY, "Claude/GPT"))
        )
    } else {
        listOf(QuotaEntry("GEMINI AGY", "GEMINI", agy, agy.windowFor(WindowKind.FIVE_HOUR), agy.windowFor(WindowKind.WEEKLY)))
    }
    return base + agyRows
}

/** Three headline entries (GPT / CLAUDE / GEMINI) for standby, mini widget and notification. */
fun headlineEntries(snapshot: QuotaSnapshot, nowMs: Long = System.currentTimeMillis()): List<QuotaEntry> {
    val gpt = snapshot[ProviderId.CODEX].withAutoResetApplied(nowMs)
    val claude = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowMs)
    val agy = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowMs)
    return listOf(
        QuotaEntry("GPT", "GPT", gpt, gpt.windowFor(WindowKind.FIVE_HOUR), gpt.windowFor(WindowKind.WEEKLY)),
        QuotaEntry("CLAUDE", "CLD", claude, claude.windowFor(WindowKind.FIVE_HOUR), claude.windowFor(WindowKind.WEEKLY)),
        QuotaEntry(
            "GEMINI", "GEM", agy,
            agy.windowFor(WindowKind.FIVE_HOUR, "Gemini") ?: agy.windowFor(WindowKind.FIVE_HOUR),
            agy.windowFor(WindowKind.WEEKLY, "Gemini") ?: agy.windowFor(WindowKind.WEEKLY)
        )
    )
}

/** Low = remaining at or below the user's warning threshold (default 20%). */
fun QuotaWindow.isLow(settings: AppSettings): Boolean =
    remainingPercent <= (100 - settings.thresholdUsedPercent).toDouble()

fun QuotaWindow.shown(settings: AppSettings): Int = displayPercent(settings.displayMetricMode).roundToInt()

fun QuotaWindow.fillFraction(settings: AppSettings): Float =
    (displayPercent(settings.displayMetricMode) / 100.0).toFloat().coerceIn(0f, 1f)

// ═════════════════════════════════════════════════════════════════════════════
// Visual atoms
// ═════════════════════════════════════════════════════════════════════════════

/** A row of dots; the first [progress] share of them is filled. */
@Composable
fun DotBar(
    progress: Float,
    modifier: Modifier = Modifier,
    fill: Color = Fg,
    track: Color = InkTrack,
    pitch: Dp = 6.dp,
    marker: Float? = null,
    markerColor: Color = FgMuted
) {
    val animated by animateFloatAsState(progress.coerceIn(0f, 1f), tween(700), label = "dotbar")
    Canvas(modifier = modifier.fillMaxWidth().height(pitch * (if (marker != null) 1.8f else 1f))) {
        val step = pitch.toPx()
        val radius = step * 0.3f
        val count = floor(size.width / step).toInt().coerceAtLeast(1)
        val filled = (count * animated).roundToInt()
        for (i in 0 until count) {
            drawCircle(
                color = if (i < filled) fill else track,
                radius = radius,
                center = Offset(step * i + step / 2f, size.height / 2f)
            )
        }
        // Pace marker: where usage "should" be at this point of the window.
        if (marker != null) {
            val x = (count * marker.coerceIn(0f, 1f)).coerceIn(0f, count.toFloat()) * step
            drawLine(markerColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = step * 0.22f)
        }
    }
}

/** Dot column chart: one column per time bucket, lit from the bottom up to the value. */
@Composable
fun DotSparkline(values: List<Float>, modifier: Modifier = Modifier, rows: Int = 6, fill: Color = Fg, track: Color = InkTrack, pitch: Dp = 7.dp) {
    Canvas(modifier = modifier.fillMaxWidth().height(pitch * rows)) {
        val step = pitch.toPx()
        val radius = step * 0.3f
        val cols = floor(size.width / step).toInt().coerceAtLeast(1)
        if (values.isEmpty()) return@Canvas
        for (c in 0 until cols) {
            val idx = ((c.toFloat() / cols) * values.size).toInt().coerceIn(0, values.lastIndex)
            val lit = (values[idx].coerceIn(0f, 1f) * rows).roundToInt()
            for (r in 0 until rows) {
                drawCircle(
                    color = if (r < lit) fill else track,
                    radius = radius,
                    center = Offset(step * c + step / 2f, size.height - (step * r + step / 2f))
                )
            }
        }
    }
}

/** Refresh icon that spins while [spinning] — the one refresh affordance used on every screen. */
@Composable
fun RefreshGlyph(spinning: Boolean, modifier: Modifier = Modifier, tint: Color = Fg, size: Dp = 18.dp, contentDescription: String? = null) {
    val transition = rememberInfiniteTransition(label = "refresh")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing)),
        label = "refreshAngle"
    )
    Icon(
        Icons.Default.Refresh,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size).rotate(if (spinning) angle else 0f)
    )
}

/**
 * Sync label next to a refresh button: "SYNC…" while running, "SYNC ✓ 09:31" (or "SYNC FAIL ●") for a few
 * seconds after a refresh, then the plain last-sync time.
 */
@Composable
fun syncLabel(running: Boolean, finishedAtMs: Long, ok: Boolean, lastSyncMs: Long): Pair<String, Boolean> {
    var flash by remember { mutableStateOf(false) }
    LaunchedEffect(finishedAtMs) {
        if (finishedAtMs > 0L && System.currentTimeMillis() - finishedAtMs < 5_000L) {
            flash = true
            delay(3_000L)
        }
        flash = false
    }
    val clock = com.quotapulse.app.data.model.TimeFormatter.formatClockTime(lastSyncMs)
    return when {
        running -> "SYNC…" to false
        flash && ok -> "SYNC ✓ $clock" to false
        flash -> "SYNC FAIL ●" to true
        lastSyncMs > 0L -> "SYNC $clock" to false
        else -> "" to false
    }
}

@Composable
fun DotNumber(text: String, size: TextUnit, color: Color = Fg, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = color,
        fontFamily = DotFont,
        fontWeight = FontWeight.Black,
        fontSize = size,
        lineHeight = size,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
    )
}

@Composable
fun Mono(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Fg,
    size: TextUnit = 11.sp,
    bold: Boolean = false,
    spacing: TextUnit = 1.sp
) {
    // Space Mono has no "↻" glyph; draw it as an inline icon so it matches the text.
    val hasReset = text.contains('↻')
    val annotated = buildAnnotatedString {
        text.split('↻').forEachIndexed { i, part ->
            if (i > 0) appendInlineContent(RESET_ICON_ID, "↻")
            append(part)
        }
    }
    val inline = if (hasReset) {
        mapOf(
            RESET_ICON_ID to InlineTextContent(
                Placeholder(size * 1.05f, size, PlaceholderVerticalAlign.TextCenter)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, tint = color, modifier = Modifier.fillMaxSize())
            }
        )
    } else {
        emptyMap()
    }
    Text(
        text = annotated,
        inlineContent = inline,
        color = color,
        fontFamily = MonoFont,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontSize = size,
        letterSpacing = spacing,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

private const val RESET_ICON_ID = "reset"

/** Pill button: filled paper (primary) or hairline outline. */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    onPaper: Boolean = false,
    height: Dp = 44.dp
) {
    val bg = when {
        primary && onPaper -> PaperText
        primary -> Paper
        else -> Color.Transparent
    }
    val fg = when {
        primary && onPaper -> Fg
        primary -> PaperText
        onPaper -> PaperText
        else -> Fg
    }
    val border = if (primary) Color.Transparent else if (onPaper) Color(0xFFBDBDBD) else Color(0xFF333333)
    Box(
        modifier = modifier
            .heightIn(min = height)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Mono(text = text, color = fg, size = 11.sp, bold = true)
    }
}

/** B switch: paper track + ink knob when on. */
@Composable
fun DotSwitch(checked: Boolean, onChange: (Boolean) -> Unit, label: String, onPaper: Boolean = false) {
    val track = when {
        onPaper && checked -> PaperText
        checked -> Paper
        else -> Color(0xFF333333)
    }
    val knob = when {
        onPaper && checked -> Paper
        checked -> PaperText
        else -> FgMuted
    }
    Box(
        modifier = Modifier
            .size(width = 48.dp, height = 28.dp)
            .clip(CircleShape)
            .background(track)
            .clickable(role = Role.Switch) { onChange(!checked) }
            .semantics { contentDescription = label }
            .padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(knob))
    }
}

/** Segmented pill selector. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .border(1.dp, InkLine, RoundedCornerShape(999.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (on) Paper else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Mono(text = label, color = if (on) PaperText else FgMuted, size = 10.sp, bold = on)
            }
        }
    }
}

/** Number color: red when low, else the given normal color. */
fun numberColor(window: QuotaWindow?, settings: AppSettings, normal: Color = Fg): Color =
    if (window != null && window.isLow(settings)) Alert else normal
