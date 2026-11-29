package com.cartdash.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Immutable
data class DashColors(
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val outline: Color,
    val text: Color,
    val textDim: Color,
    val accent: Color,
    val good: Color,
    val warn: Color,
    val bad: Color,
    val isNight: Boolean,
)

val NightColors = DashColors(
    background = Color(0xFF07090D),
    surface = Color(0xFF11151C),
    surfaceHigh = Color(0xFF1A2029),
    outline = Color(0xFF262E3A),
    text = Color(0xFFF2F5F9),
    textDim = Color(0xFF8A94A6),
    accent = Color(0xFF39C6FF),
    good = Color(0xFF3DFFA2),
    warn = Color(0xFFFFB020),
    bad = Color(0xFFFF4D6D),
    isNight = true,
)

val DayColors = DashColors(
    background = Color(0xFFE9EDF2),
    surface = Color(0xFFFFFFFF),
    surfaceHigh = Color(0xFFF2F4F8),
    outline = Color(0xFFD5DBE3),
    text = Color(0xFF0E1420),
    textDim = Color(0xFF5B6678),
    accent = Color(0xFF0091D5),
    good = Color(0xFF0FA968),
    warn = Color(0xFFC77700),
    bad = Color(0xFFD62F4B),
    isNight = false,
)

data class DashUi(val colors: DashColors, val animations: Boolean)

val LocalDash = staticCompositionLocalOf { DashUi(NightColors, true) }

object Dash {
    val colors: DashColors @Composable get() = LocalDash.current.colors
    val animations: Boolean @Composable get() = LocalDash.current.animations
}

private val DashTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Light, fontSize = 112.sp, letterSpacing = (-4).sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 26.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 17.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 15.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.8.sp),
)

@Composable
fun CartDashTheme(night: Boolean, animations: Boolean, content: @Composable () -> Unit) {
    val c = if (night) NightColors else DayColors
    val scheme = if (night) darkColorScheme(
        primary = c.accent, onPrimary = Color.Black, background = c.background, surface = c.surface,
        surfaceVariant = c.surfaceHigh, onSurface = c.text, onSurfaceVariant = c.textDim, outline = c.outline,
        error = c.bad, secondaryContainer = c.accent.copy(alpha = 0.22f), onSecondaryContainer = c.text,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surfaceHigh, surfaceContainerHighest = c.surfaceHigh,
    ) else lightColorScheme(
        primary = c.accent, onPrimary = Color.White, background = c.background, surface = c.surface,
        surfaceVariant = c.surfaceHigh, onSurface = c.text, onSurfaceVariant = c.textDim, outline = c.outline,
        error = c.bad, secondaryContainer = c.accent.copy(alpha = 0.18f), onSecondaryContainer = c.text,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surfaceHigh, surfaceContainerHighest = c.surfaceHigh,
    )
    CompositionLocalProvider(LocalDash provides DashUi(c, animations)) {
        MaterialTheme(colorScheme = scheme, typography = DashTypography, content = content)
    }
}
