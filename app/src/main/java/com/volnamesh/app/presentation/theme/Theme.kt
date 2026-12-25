package com.volnamesh.app.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val ColorContainerOrange = Color(0xFF3A1B0D)
private val ColorContainerCyan = Color(0xFF0C2B36)

private val TacticalColorScheme = darkColorScheme(
    primary = SignalOrange,
    onPrimary = OnSignalOrange,
    primaryContainer = ColorContainerOrange,
    onPrimaryContainer = TextPrimary,
    secondary = CyberCyan,
    onSecondary = ObsidianBg,
    secondaryContainer = ColorContainerCyan,
    onSecondaryContainer = TextPrimary,
    tertiary = RadarEmerald,
    onTertiary = ObsidianBg,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFF1A202B),
    onSurfaceVariant = TextSecondary,
    error = AlertCrimson,
    onError = TextPrimary,
    outline = BorderSubtle,
    outlineVariant = Color(0xFF343E4E),
    scrim = Color(0xB8000000)
)

@Composable
fun VolnaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TacticalColorScheme,
        content = content
    )
}

@Composable
fun VolnaMeshTheme(content: @Composable () -> Unit) = VolnaTheme(content)
