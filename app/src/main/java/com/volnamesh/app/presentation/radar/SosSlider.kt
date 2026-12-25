package com.volnamesh.app.presentation.radar

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.consume
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.volnamesh.app.presentation.theme.AlertCrimson
import com.volnamesh.app.presentation.theme.SurfaceCard
import com.volnamesh.app.presentation.theme.TextPrimary
import com.volnamesh.app.presentation.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun SosSlider(
    enabled: Boolean,
    busy: Boolean,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = modifier
            .height(68.dp)
            .clip(RoundedCornerShape(34.dp))
            .background(if (enabled && !busy) AlertCrimson.copy(alpha = 0.16f) else SurfaceCard)
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val thumbSizePx = with(density) { 54.dp.toPx() }
        val maxOffset = (widthPx - thumbSizePx - with(density) { 8.dp.toPx() }).coerceAtLeast(0f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(enabled, busy, widthPx) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            if (enabled && !busy) {
                                dragOffset = (dragOffset + amount).coerceIn(0f, maxOffset)
                            }
                        },
                        onDragEnd = {
                            if (enabled && !busy && dragOffset >= maxOffset * 0.78f) {
                                onConfirm()
                            }
                            dragOffset = 0f
                        },
                        onDragCancel = { dragOffset = 0f }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = when {
                    busy -> "ОТПРАВЛЯЕМ SOS…"
                    !enabled -> "НУЖЕН GPS-ФИКС"
                    else -> "СДВИНЬ ДЛЯ SOS"
                },
                color = if (enabled && !busy) AlertCrimson else TextSecondary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 4.dp)
                    .offset { IntOffset(dragOffset.roundToInt(), 0) }
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(if (enabled && !busy) AlertCrimson else Color(0xFF414855)),
                contentAlignment = Alignment.Center
            ) {
                Text("SOS", color = TextPrimary, fontWeight = FontWeight.Black)
            }
        }
    }
}
