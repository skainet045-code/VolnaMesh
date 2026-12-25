package com.volnamesh.app.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val WaveColorScheme = lightColorScheme(
    primary = WaveBlue,
    secondary = WaveDark,
    tertiary = WaveLightBlue
)

@Composable
fun VolnaMeshTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = WaveColorScheme, content = content)
}
