package com.volnamesh.app.presentation.radar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.volnamesh.app.presentation.components.TacticalCard
import com.volnamesh.app.presentation.theme.AlertCrimson
import com.volnamesh.app.presentation.theme.CyberCyan
import com.volnamesh.app.presentation.theme.TextPrimary
import com.volnamesh.app.presentation.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun OfflineCompass(
    receivedSos: ReceivedSos,
    distanceMeters: Float?,
    relativeBearingDegrees: Float?,
    modifier: Modifier = Modifier
) {
    TacticalCard(modifier = modifier) {
        Text(
            "SOS / OFFLINE COMPASS",
            color = AlertCrimson,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Пострадавший: ${receivedSos.payload.callSign}",
            modifier = Modifier.padding(top = 5.dp),
            color = TextPrimary,
            style = MaterialTheme.typography.titleMedium
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Canvas(modifier = Modifier.size(152.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = size.minDimension * 0.42f
                drawCircle(
                    color = CyberCyan.copy(alpha = 0.24f),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
                drawLine(
                    color = CyberCyan.copy(alpha = 0.26f),
                    start = Offset(center.x, center.y - radius),
                    end = Offset(center.x, center.y + radius),
                    strokeWidth = 1.dp.toPx()
                )
                drawLine(
                    color = CyberCyan.copy(alpha = 0.26f),
                    start = Offset(center.x - radius, center.y),
                    end = Offset(center.x + radius, center.y),
                    strokeWidth = 1.dp.toPx()
                )
                if (relativeBearingDegrees != null) {
                    rotate(relativeBearingDegrees, pivot = center) {
                        val arrow = Path().apply {
                            moveTo(center.x, center.y - radius * 0.82f)
                            lineTo(center.x - radius * 0.22f, center.y + radius * 0.28f)
                            lineTo(center.x, center.y + radius * 0.12f)
                            lineTo(center.x + radius * 0.22f, center.y + radius * 0.28f)
                            close()
                        }
                        drawPath(arrow, color = AlertCrimson)
                        drawCircle(AlertCrimson, radius = 3.dp.toPx(), center = center)
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("ДИСТАНЦИЯ", color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                Text(
                    distanceMeters?.let { "≈ " + formatDistance(it) } ?: "GPS…",
                    color = TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text("НАПРАВЛЕНИЕ", color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                Text(
                    relativeBearingDegrees?.let { "${it.roundToInt()}°" } ?: "—",
                    color = CyberCyan,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleLarge
                )
            }
        }
        Text(
            "Дистанция приблизительная: точность зависит от GPS. Азимут скорректирован по магнитному склонению; карта и интернет не используются.",
            modifier = Modifier.padding(top = 10.dp),
            color = TextSecondary,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun formatDistance(meters: Float): String =
    if (meters >= 1_000f) "%.2f км".format(meters / 1_000f)
    else "${meters.roundToInt()} м"
