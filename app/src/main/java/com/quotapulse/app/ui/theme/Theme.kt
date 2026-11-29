package com.quotapulse.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// ── Surfaces (deep, slightly blue-tinted neutrals) ───────────────────────────
val DarkBg = Color(0xFF07090E)
val CardSurface = Color(0xFF10141C)
val CardSurfaceAlt = Color(0xFF171D28)
val BorderSubtle = Color(0xFF222A38)
val TrackColor = Color(0xFF1E2532)

// ── Text ────────────────────────────────────────────────────────────────────
val TextPrimary = Color(0xFFF5F7FA)
val TextSecondary = Color(0xFFB8C2D3)
val TextMuted = Color(0xFF6E7A90)

// ── Brand accents ───────────────────────────────────────────────────────────
val CodexColor = Color(0xFF34D399)
val ClaudeColor = Color(0xFFF0936F)
val GeminiColor = Color(0xFF60A5FA)
val IndigoColor = Color(0xFFA78BFA)

// Second stop for brand gradients (rings / bars)
val CodexColorDeep = Color(0xFF0EA5A0)
val ClaudeColorDeep = Color(0xFFD9577A)
val GeminiColorDeep = Color(0xFF7C6CF6)
val IndigoColorDeep = Color(0xFF6366F1)

val WarnColor = Color(0xFFFBBF24)
val DangerColor = Color(0xFFF87171)

fun statusColorFor(usedPercent: Double, brandColor: Color): Color = when {
    usedPercent >= 90.0 -> DangerColor
    usedPercent >= 75.0 -> WarnColor
    else -> brandColor
}

/** Returns the deep gradient partner for a brand color (falls back to a darker tint). */
fun deepPartnerFor(color: Color): Color = when (color) {
    CodexColor -> CodexColorDeep
    ClaudeColor -> ClaudeColorDeep
    GeminiColor -> GeminiColorDeep
    IndigoColor -> IndigoColorDeep
    WarnColor -> Color(0xFFF97316)
    DangerColor -> Color(0xFFE11D48)
    else -> color.copy(alpha = 0.7f)
}

fun brandGradient(color: Color): Brush =
    Brush.linearGradient(listOf(color, deepPartnerFor(color)))

/** Subtle vertical card fill with a faint brand glow at the top. */
fun cardGlow(color: Color): Brush =
    Brush.verticalGradient(
        0f to color.copy(alpha = 0.10f),
        0.45f to CardSurface,
        1f to CardSurface
    )

private val DarkScheme = darkColorScheme(
    primary = GeminiColor,
    onPrimary = Color(0xFF04131E),
    secondary = CodexColor,
    tertiary = ClaudeColor,
    background = DarkBg,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = CardSurfaceAlt,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = CardSurface,
    outline = BorderSubtle,
    error = DangerColor
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.1).sp),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
)

@Composable
fun QuotaPulseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = AppTypography,
        content = content
    )
}
