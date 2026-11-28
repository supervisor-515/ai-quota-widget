package com.quotapulse.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val DarkBg = Color(0xFF0B0F17)
val CardSurface = Color(0xFF141B27)
val CardSurfaceAlt = Color(0xFF1B2436)
val BorderSubtle = Color(0xFF263348)

val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFFCBD5E1)
val TextMuted = Color(0xFF8192AB)

val CodexColor = Color(0xFF10B981)
val ClaudeColor = Color(0xFFE07A5F)
val GeminiColor = Color(0xFF38BDF8)
val IndigoColor = Color(0xFF818CF8)

val WarnColor = Color(0xFFF59E0B)
val DangerColor = Color(0xFFEF4444)

fun statusColorFor(usedPercent: Double, brandColor: Color): Color = when {
    usedPercent >= 90.0 -> DangerColor
    usedPercent >= 75.0 -> WarnColor
    else -> brandColor
}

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
    outline = BorderSubtle,
    error = DangerColor
)

@Composable
fun QuotaPulseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}
