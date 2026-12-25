package com.volnamesh.app.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val WaveColorScheme = darkColorScheme(
    primary = WavePrimary,
    onPrimary = WaveOnPrimary,
    secondary = WaveSecondary,
    onSecondary = WaveBackground,
    tertiary = WaveSecondary,
    background = WaveBackground,
    onBackground = WaveOnBackground,
    surface = WaveSurface,
    onSurface = WaveOnSurface,
    surfaceVariant = WaveSurfaceVariant,
    onSurfaceVariant = WaveOnSurfaceVariant,
    outline = WaveOutline,
    error = WaveError
)

@Composable
fun VolnaMeshTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WaveColorScheme,
        content = content
    )
}
