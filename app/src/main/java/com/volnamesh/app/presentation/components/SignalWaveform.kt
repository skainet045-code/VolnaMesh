package com.volnamesh.app.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.volnamesh.app.presentation.theme.RadarEmerald
import com.volnamesh.app.presentation.theme.SignalOrange
import kotlin.math.abs
import kotlin.math.sin

/** Visualizes the actual RMS StateFlow supplied by PttAudioRecorder. */
@Composable
fun SignalWaveform(
    level: Float,
    transmitting: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = 70.dp
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val safeLevel = level.coerceIn(0f, 1f)
        val centerY = size.height / 2f
        val count = 44
        val step = size.width / (count + 1)
        val maximumAmplitude = size.height * 0.45f
        val baseAmplitude = if (transmitting) 0.06f else 0.025f
        val color = if (transmitting) SignalOrange else RadarEmerald
        for (index in 0 until count) {
            val x = step * (index + 1)
            val curve = abs(sin(index * 0.72f)) * (0.25f + safeLevel * 0.75f)
            val amplitude = maximumAmplitude * maxOf(baseAmplitude, curve * safeLevel)
            drawLine(
                color = color.copy(alpha = 0.25f + safeLevel * 0.75f),
                start = Offset(x, centerY - amplitude),
                end = Offset(x, centerY + amplitude),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}
