package com.yezdiconnect.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.yezdiconnect.app.R

/** Yellow Falcon obsidian palette. The app is dark-only. */
object YezdiColors {
    val Background = Color(0xFF060709)
    val Surface = Color(0xFF11141B)
    val SurfaceHigh = Color(0xFF191E28)
    val Outline = Color(0xFF252B37)
    val OutlineVariant = Color(0xFF1A1F29)
    val Text = Color(0xFFF3F4F6)
    val Muted = Color(0xFF949BA6)
    val Dim = Color(0xFF5B616C)
    val Accent = Color(0xFFF4C414)
    /** Text on [Accent]: pure obsidian, for crisp daylight contrast (~12:1 indoors, ~2.7:1 outdoors). */
    val OnAccent = Color(0xFF060709)
    val Ok = Color(0xFF2EC971)
    /** Aviation amber-orange, kept strictly separate from Falcon Yellow [Accent]. */
    val Warn = Color(0xFFFF7A1A)
    /** Deep dark amber-brown behind [Text] or [Warn], keeping outdoor contrast readable. */
    val WarnBg = Color(0xFF261406)
    val Error = Color(0xFFFF7A6B)
    val ErrorBg = Color(0xFF2D1414)
    /** Red as on a warning lamp: stop. [Error] is for text about things that went wrong. */
    val Stop = Color(0xFFE53935)
    /** Behind white text: in daylight, dark text on red is the hardest to read. */
    val StopBg = Color(0xFFC62828)
}

/** B612, made for cockpit screens: only for instrument numbers on the Bike tab, never for words. */
val InstrumentFont = FontFamily(Font(R.font.b612_bold, FontWeight.Bold))

private val colors = darkColorScheme(
    primary = YezdiColors.Accent,
    onPrimary = YezdiColors.OnAccent,
    primaryContainer = YezdiColors.Accent.copy(alpha = 0.16f),
    onPrimaryContainer = YezdiColors.Accent,
    secondary = YezdiColors.Ok,
    onSecondary = Color.White,
    background = YezdiColors.Background,
    onBackground = YezdiColors.Text,
    surface = YezdiColors.Surface,
    onSurface = YezdiColors.Text,
    surfaceVariant = YezdiColors.SurfaceHigh,
    onSurfaceVariant = YezdiColors.Muted,
    surfaceContainer = YezdiColors.Surface,
    surfaceContainerLow = YezdiColors.Surface,
    surfaceContainerHigh = YezdiColors.SurfaceHigh,
    surfaceContainerHighest = YezdiColors.SurfaceHigh,
    outline = YezdiColors.Outline,
    outlineVariant = YezdiColors.OutlineVariant,
    error = YezdiColors.Error,
    errorContainer = YezdiColors.ErrorBg,
    onErrorContainer = YezdiColors.Error,
)

private val type = Typography(
    // Screen title: "RIDES"
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 34.sp),
    // Stat value
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    // Section label: "HOW TO CONNECT"
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.12.em),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun YezdiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type, shapes = shapes, content = content)
}
