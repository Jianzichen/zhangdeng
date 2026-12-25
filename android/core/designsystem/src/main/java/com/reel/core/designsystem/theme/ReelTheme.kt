package com.reel.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object ReelColors {
    val Ink = Color(0xFF16130F)
    val Ink2 = Color(0xFF1F1B16)
    val Ink3 = Color(0xFF2A251E)
    val Paper = Color(0xFFEFE7DA)
    val Dim = Color(0xFFA0968A)
    val Faint = Color(0xFF6C6358)
    val Lamp = Color(0xFFE9B872)
    val LampInk = Color(0xFF2B1F0E)
    val Line = Color(0x1FEFE7DA)
    val LiveRed = Color(0xFFE2614B)
    val FastGreen = Color(0xFF9CC49A)
    val BodyText = Color(0xFFD6CDBF)
}

private val ReelColorScheme = darkColorScheme(
    primary = ReelColors.Lamp,
    onPrimary = ReelColors.LampInk,
    secondary = ReelColors.Lamp,
    onSecondary = ReelColors.LampInk,
    background = ReelColors.Ink,
    onBackground = ReelColors.Paper,
    surface = ReelColors.Ink2,
    onSurface = ReelColors.Paper,
    surfaceVariant = ReelColors.Ink3,
    onSurfaceVariant = ReelColors.Dim,
    outline = ReelColors.Line,
    error = ReelColors.LiveRed
)

val ReelTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Black,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 1.4.sp,
        fontFeatureSettings = "tnum",
        color = ReelColors.Paper
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Black,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.8.sp,
        fontFeatureSettings = "tnum",
        color = ReelColors.Paper
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        color = ReelColors.Paper
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.4.sp,
        fontFeatureSettings = "tnum",
        color = ReelColors.Paper
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = ReelColors.Paper
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.5.sp,
        lineHeight = 26.sp,
        color = ReelColors.BodyText
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = ReelColors.Dim
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
        color = ReelColors.Dim
    )
)

@Composable
fun ReelTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ReelColorScheme,
        typography = ReelTypography,
        content = content
    )
}
