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
    primary = VolnaColors.WalkieCyan,
    onPrimary = VolnaColors.BackgroundDeep,
    primaryContainer = VolnaColors.SurfaceElevated,
    onPrimaryContainer = VolnaColors.TextPrimary,
    secondary = VolnaColors.MessengerEmerald,
    onSecondary = VolnaColors.BackgroundDeep,
    secondaryContainer = VolnaColors.SurfaceElevated,
    onSecondaryContainer = VolnaColors.TextPrimary,
    tertiary = VolnaColors.WalkieAmber,
    onTertiary = VolnaColors.BackgroundDeep,
    background = VolnaColors.BackgroundDeep,
    onBackground = VolnaColors.TextPrimary,
    surface = VolnaColors.SurfaceCard,
    onSurface = VolnaColors.TextPrimary,
    surfaceVariant = VolnaColors.SurfaceElevated,
    onSurfaceVariant = VolnaColors.TextSecondary,
    outline = VolnaColors.Outline,
    outlineVariant = VolnaColors.Outline,
    error = VolnaColors.AlertCrimson,
    onError = VolnaColors.TextPrimary
)

private val VolnaTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.6.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 0.3.sp)
)

private val VolnaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun VolnaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = VolnaDarkScheme, typography = VolnaTypography, shapes = VolnaShapes, content = content)
}
