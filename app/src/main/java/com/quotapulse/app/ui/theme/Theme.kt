package com.quotapulse.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.quotapulse.app.R

// ── B · Dot Matrix palette ──────────────────────────────────────────────────
val Ink = Color(0xFF000000)          // screen background
val InkRaised = Color(0xFF111111)    // raised tile
val InkLine = Color(0xFF262626)      // hairline divider
val InkTrack = Color(0xFF2E2E2E)     // empty dot
val Paper = Color(0xFFEDEDED)        // light card / primary button
val PaperText = Color(0xFF111111)
val Fg = Color(0xFFF2F2F2)           // primary text
val FgMuted = Color(0xFF9A9A9A)      // secondary text
val FgDim = Color(0xFF8A8A8A)        // filled dot (weekly)
val Alert = Color(0xFFFF3B42)        // the only accent: low quota / error
val AlertOnPaper = Color(0xFFB5121B)

// ── Fonts ───────────────────────────────────────────────────────────────────
val DotFont = FontFamily(Font(R.font.doto_black, FontWeight.Black))
val MonoFont = FontFamily(
    Font(R.font.space_mono_regular, FontWeight.Normal),
    Font(R.font.space_mono_bold, FontWeight.Bold)
)

private val DarkScheme = darkColorScheme(
    primary = Paper,
    onPrimary = PaperText,
    secondary = Paper,
    tertiary = Paper,
    background = Ink,
    onBackground = Fg,
    surface = InkRaised,
    onSurface = Fg,
    surfaceVariant = Color(0xFF181818),
    onSurfaceVariant = Color(0xFFC4C4C4),
    surfaceContainer = InkRaised,
    outline = InkLine,
    error = Alert
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontFamily = MonoFont, fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontFamily = MonoFont, fontSize = 15.sp, fontWeight = FontWeight.Bold),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = MonoFont, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
    labelSmall = TextStyle(fontFamily = MonoFont, fontSize = 10.sp, letterSpacing = 1.sp)
)

@Composable
fun QuotaPulseTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, typography = AppTypography, content = content)
}
