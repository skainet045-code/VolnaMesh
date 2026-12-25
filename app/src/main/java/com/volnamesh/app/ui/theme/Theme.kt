package com.volnamesh.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val VolnaDarkScheme = darkColorScheme(
    primary = VolnaColors.SignalOrange,
    onPrimary = VolnaColors.ObsidianBg,
    primaryContainer = VolnaColors.SurfaceRaised,
    onPrimaryContainer = VolnaColors.TextPrimary,
    secondary = VolnaColors.CyberCyan,
    onSecondary = VolnaColors.ObsidianBg,
    secondaryContainer = VolnaColors.SurfaceRaised,
    onSecondaryContainer = VolnaColors.TextPrimary,
    tertiary = VolnaColors.RadarEmerald,
    onTertiary = VolnaColors.ObsidianBg,
    background = VolnaColors.ObsidianBg,
    onBackground = VolnaColors.TextPrimary,
    surface = VolnaColors.SurfaceCard,
    onSurface = VolnaColors.TextPrimary,
    surfaceVariant = VolnaColors.SurfaceRaised,
    onSurfaceVariant = VolnaColors.TextSecondary,
    outline = VolnaColors.BorderSubtle,
    outlineVariant = VolnaColors.BorderSubtle,
    error = VolnaColors.AlertCrimson,
    onError = VolnaColors.TextPrimary
)

private val VolnaTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp
    ),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.6.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        letterSpacing = 0.4.sp
    )
)

private val VolnaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(28.dp)
)

@Composable
fun VolnaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VolnaDarkScheme,
        typography = VolnaTypography,
        shapes = VolnaShapes,
        content = content
    )
}
