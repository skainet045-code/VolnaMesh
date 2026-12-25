package com.volnamesh.app.presentation.radar

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.volnamesh.app.data.transport.ble.BleDiscoveredPeer
import com.volnamesh.app.presentation.theme.AlertCrimson
import com.volnamesh.app.presentation.theme.CyberCyan
import com.volnamesh.app.presentation.theme.RadarEmerald
import com.volnamesh.app.presentation.theme.TextSecondary
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sonar-like peer map. Dot angle is a stable visual slot, not a radio direction estimate.
 * Radius bands reflect RSSI strength only; BLE RSSI is not calibrated ranging.
 */
@Composable
fun RadarCanvas(
    peers: List<BleDiscoveredPeer>,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "radar-sweep")
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5_000),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep-angle"
    )

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(292.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension * 0.45f
            val rings = listOf(0.28f, 0.56f, 0.84f)
            rings.forEach { fraction ->
                drawCircle(
                    color = CyberCyan.copy(alpha = 0.20f),
                    radius = radius * fraction,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
            drawLine(
                color = CyberCyan.copy(alpha = 0.30f),
                start = Offset(center.x - radius, center.y),
                end = Offset(center.x + radius, center.y),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = CyberCyan.copy(alpha = 0.30f),
                start = Offset(center.x, center.y - radius),
                end = Offset(center.x, center.y + radius),
                strokeWidth = 1.dp.toPx()
            )

            val radians = Math.toRadians(sweepAngle.toDouble())
            val beamEnd = Offset(
                x = center.x + cos(radians).toFloat() * radius,
                y = center.y + sin(radians).toFloat() * radius
            )
            drawLine(
                color = CyberCyan.copy(alpha = 0.78f),
                start = center,
                end = beamEnd,
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )

            peers.forEach { peer ->
                val angle = ((peer.nodeId.hashCode() and Int.MAX_VALUE) % 360).toDouble()
                val band = when {
                    peer.rssi >= -55 -> 0.24f
                    peer.rssi >= -70 -> 0.45f
                    peer.rssi >= -85 -> 0.67f
                    else -> 0.86f
                }
                val pointRadius = radius * band
                val pointAngle = Math.toRadians(angle)
                val point = Offset(
                    center.x + cos(pointAngle).toFloat() * pointRadius,
                    center.y + sin(pointAngle).toFloat() * pointRadius
                )
                val color = if (peer.sosBeaconActive) AlertCrimson else RadarEmerald
                drawCircle(color.copy(alpha = 0.18f), radius = 11.dp.toPx(), center = point)
                drawCircle(color, radius = 4.dp.toPx(), center = point)
            }

            drawCircle(
                color = CyberCyan,
                radius = 4.dp.toPx(),
                center = center
            )
        }

        if (peers.isEmpty()) {
            Text(
                text = "ПОИСК УЗЛОВ",
                color = TextSecondary,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
