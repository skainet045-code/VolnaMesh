package com.volnamesh.app.presentation.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.volnamesh.app.domain.transport.NetworkMode
import com.volnamesh.app.presentation.theme.CyberCyan
import com.volnamesh.app.presentation.theme.RadarEmerald
import com.volnamesh.app.presentation.theme.SignalOrange
import com.volnamesh.app.presentation.theme.TextSecondary

@Composable
fun LiveStatusHeader(
    networkMode: NetworkMode,
    nearbyNodes: Int,
    longRangeEnabled: Boolean,
    onLongRangeChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val online = networkMode == NetworkMode.ONLINE_HYBRID
    val accent = if (online) RadarEmerald else CyberCyan
    val pulse by rememberInfiniteTransition(label = "mesh-status")
        .animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(950),
                repeatMode = RepeatMode.Reverse
            ),
            label = "status-pulse"
        )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(
            modifier = Modifier
                .size(9.dp)
                .alpha(pulse)
                .background(accent, CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = if (online) "ОНЛАЙН + MESH" else "ОФЛАЙН ЭФИР",
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "NODES: %02d".format(nearbyNodes),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                fontFamily = FontFamily.Monospace
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "LONG RANGE",
                style = MaterialTheme.typography.labelSmall,
                color = if (longRangeEnabled) SignalOrange else TextSecondary,
                fontWeight = FontWeight.Bold
            )
            Switch(
                checked = longRangeEnabled,
                onCheckedChange = onLongRangeChanged
            )
        }
    }
}
