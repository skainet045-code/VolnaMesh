package com.volnamesh.app.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.volnamesh.app.domain.transport.NetworkMode
import com.volnamesh.app.ui.theme.VolnaColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class RadioRadarDestination { RADIO, RADAR }

data class RadarSignalDot(
    val nodeId: String,
    val rssiDbm: Int,
    val sosBeaconActive: Boolean
)

@Composable
fun TacticalPanel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(8.dp, shape, ambientColor = VolnaColors.Brass.copy(alpha = 0.08f)),
        shape = shape,
        color = VolnaColors.SurfaceCard,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(VolnaColors.BrassMuted.copy(alpha = 0.65f), VolnaColors.BorderSubtle, VolnaColors.BorderSubtle.copy(alpha = 0.55f))
            )
        ),
        content = content
    )
}

@Composable
fun LiveStatusHeader(
    networkMode: NetworkMode,
    nearbyPeerCount: Int,
    longRangeEnabled: Boolean,
    codedPhySupported: Boolean,
    actualPhy: String,
    longRangeControlEnabled: Boolean = true,
    onLongRangeChange: (Boolean) -> Unit,
    bridgeEnabled: Boolean = false,
    onBridgeChange: (Boolean) -> Unit = {},
    onOpenProfile: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val online = networkMode == NetworkMode.ONLINE_HYBRID
    val statusColor = if (online) VolnaColors.RadarEmerald else VolnaColors.SignalOrange
    val statusLabel = if (online) "СЕТЬ ДОСТУПНА" else "АВТОНОМНЫЙ РЕЖИМ"

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = VolnaColors.SurfaceCard,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            Brush.horizontalGradient(
                listOf(
                    VolnaColors.Brass.copy(alpha = 0.55f),
                    VolnaColors.BorderSubtle,
                    VolnaColors.CyberCyan.copy(alpha = 0.22f)
                )
            )
        ),
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(VolnaColors.Brass.copy(alpha = 0.24f), VolnaColors.CyberCyan.copy(alpha = 0.10f))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Mic,
                        contentDescription = null,
                        tint = VolnaColors.Brass,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "VOLNA MESH",
                        color = VolnaColors.TextPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "ЗАЩИЩЁННАЯ СЕТЬ СВЯЗИ",
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusColor.copy(alpha = 0.12f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, statusColor.copy(alpha = 0.30f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor))
                        Text(
                            statusLabel,
                            color = statusColor,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
                IconButton(onClick = onOpenProfile, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Профиль и настройки",
                        tint = VolnaColors.TextSecondary
                    )
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(VolnaColors.BorderSubtle.copy(alpha = 0.75f)))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("УЗЛЫ РЯДОМ", color = VolnaColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            nearbyPeerCount.toString().padStart(2, '0'),
                            color = VolnaColors.TextPrimary,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text("обнаружено", color = VolnaColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = VolnaColors.SurfaceRaised
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("ИНТЕРНЕТ-МОСТ", color = VolnaColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                            Text(
                                if (bridgeEnabled) "Включён" else "Выключен",
                                color = VolnaColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        Switch(
                            checked = bridgeEnabled,
                            onCheckedChange = onBridgeChange,
                            modifier = Modifier.size(width = 48.dp, height = 30.dp),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = VolnaColors.ObsidianBg,
                                checkedTrackColor = VolnaColors.CyberCyan.copy(alpha = 0.72f),
                                checkedBorderColor = VolnaColors.CyberCyan,
                                uncheckedThumbColor = VolnaColors.TextSecondary,
                                uncheckedTrackColor = VolnaColors.SurfaceDeep,
                                uncheckedBorderColor = VolnaColors.BorderSubtle
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WaveformCanvas(
    level: Float,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    val normalized = level.coerceIn(0f, 1f)
    Canvas(modifier = modifier.fillMaxWidth().height(62.dp)) {
        val count = 30
        val centerY = size.height / 2f
        val step = size.width / count
        val maxHeight = size.height * 0.43f
        val baseHeight = size.height * 0.06f
        for (index in 0 until count) {
            val shape = (sin((index + 1) * 0.77f) * 0.5f + 0.5f)
            val audioEnvelope = if (active) 0.25f + normalized * 0.75f else 0.18f
            val barHeight = baseHeight + maxHeight * shape * audioEnvelope
            val x = step * index + step / 2f
            drawLine(
                color = if (active) VolnaColors.Brass else VolnaColors.CyberCyan.copy(alpha = 0.55f),
                start = Offset(x, centerY - barHeight),
                end = Offset(x, centerY + barHeight),
                strokeWidth = (step * 0.38f).coerceAtLeast(2.dp.toPx()),
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun NavigationCapsule(
    selected: RadioRadarDestination,
    onSelected: (RadioRadarDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = VolnaColors.SurfaceCard,
        shape = CircleShape,
        border = androidx.compose.foundation.BorderStroke(1.dp, VolnaColors.BorderSubtle),
        shadowElevation = 14.dp
    ) {
        Row(
            modifier = Modifier.padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            NavigationItem(
                selected = selected == RadioRadarDestination.RADIO,
                label = "РАЦИЯ",
                destination = RadioRadarDestination.RADIO,
                onSelected = onSelected
            )
            NavigationItem(
                selected = selected == RadioRadarDestination.RADAR,
                label = "РАДАР / SOS",
                destination = RadioRadarDestination.RADAR,
                onSelected = onSelected
            )
        }
    }
}

@Composable
private fun NavigationItem(
    selected: Boolean,
    label: String,
    destination: RadioRadarDestination,
    onSelected: (RadioRadarDestination) -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.97f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "navigation-item-scale"
    )
    val tint = if (selected) VolnaColors.SignalOrange else VolnaColors.TextSecondary
    Row(
        modifier = Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (selected) VolnaColors.SignalOrange.copy(alpha = 0.12f) else VolnaColors.SurfaceCard)
            .clickable { onSelected(destination) }
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (destination == RadioRadarDestination.RADIO) {
                Icons.Outlined.Mic
            } else {
                Icons.Outlined.Explore
            },
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            color = tint,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
fun RadarSweepCanvas(
    peers: List<RadarSignalDot>,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "radar-sweep")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4_800, easing = LinearEasing)
        ),
        label = "radar-rotation"
    )

    Canvas(modifier = modifier.size(280.dp)) {
        val radius = min(size.width, size.height) / 2f - 10.dp.toPx()
        val center = Offset(size.width / 2f, size.height / 2f)
        listOf(0.32f, 0.62f, 0.94f).forEach { ring ->
            drawCircle(
                color = VolnaColors.CyberCyan.copy(alpha = 0.24f),
                radius = radius * ring,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )
        }
        drawLine(
            color = VolnaColors.CyberCyan.copy(alpha = 0.18f),
            start = Offset(center.x - radius, center.y),
            end = Offset(center.x + radius, center.y),
            strokeWidth = 1.dp.toPx()
        )
        drawLine(
            color = VolnaColors.CyberCyan.copy(alpha = 0.18f),
            start = Offset(center.x, center.y - radius),
            end = Offset(center.x, center.y + radius),
            strokeWidth = 1.dp.toPx()
        )

        val beamAngle = Math.toRadians(rotation.toDouble())
        val beamEnd = Offset(
            center.x + cos(beamAngle).toFloat() * radius,
            center.y + sin(beamAngle).toFloat() * radius
        )
        drawLine(
            brush = Brush.linearGradient(
                colors = listOf(VolnaColors.RadarEmerald, VolnaColors.RadarEmerald.copy(alpha = 0.05f)),
                start = center,
                end = beamEnd
            ),
            start = center,
            end = beamEnd,
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )

        peers.take(32).forEach { peer ->
            val strength = ((peer.rssiDbm + 100) / 65f).coerceIn(0f, 1f)
            val ringRadius = radius * (0.28f + (1f - strength) * 0.64f)
            val angle = ((peer.nodeId.hashCode().toLong() and 0x7fffffffL) % 360L) *
                (PI / 180.0)
            val point = Offset(
                center.x + cos(angle).toFloat() * ringRadius,
                center.y + sin(angle).toFloat() * ringRadius
            )
            val color = if (peer.sosBeaconActive) VolnaColors.AlertCrimson else VolnaColors.RadarEmerald
            drawCircle(
                color = color.copy(alpha = 0.18f),
                radius = if (peer.sosBeaconActive) 12.dp.toPx() else 9.dp.toPx(),
                center = point
            )
            drawCircle(
                color = color,
                radius = if (peer.sosBeaconActive) 5.dp.toPx() else 3.5.dp.toPx(),
                center = point
            )
        }
        drawCircle(
            color = VolnaColors.CyberCyan,
            radius = 4.dp.toPx(),
            center = center
        )
    }
}

@Composable
fun CompassDial(
    headingDegrees: Float?,
    relativeTargetBearingDegrees: Float?,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(230.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = min(size.width, size.height) / 2f - 8.dp.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(VolnaColors.SurfaceRaised, VolnaColors.ObsidianBg),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )
        drawCircle(
            color = VolnaColors.BorderSubtle,
            radius = radius,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
        for (tick in 0 until 36) {
            val angle = Math.toRadians((tick * 10 - 90).toDouble())
            val outer = radius - 5.dp.toPx()
            val inner = outer - if (tick % 3 == 0) 12.dp.toPx() else 6.dp.toPx()
            drawLine(
                color = if (tick % 9 == 0) VolnaColors.TextPrimary else VolnaColors.TextSecondary.copy(alpha = 0.6f),
                start = Offset(
                    center.x + cos(angle).toFloat() * inner,
                    center.y + sin(angle).toFloat() * inner
                ),
                end = Offset(
                    center.x + cos(angle).toFloat() * outer,
                    center.y + sin(angle).toFloat() * outer
                ),
                strokeWidth = if (tick % 3 == 0) 1.8.dp.toPx() else 1.dp.toPx()
            )
        }
        // Do not draw a north marker until the real sensor heading is available.
        headingDegrees?.let { heading ->
            val northAngle = Math.toRadians((-90f - heading).toDouble())
            val northPoint = Offset(
                center.x + cos(northAngle).toFloat() * (radius * 0.72f),
                center.y + sin(northAngle).toFloat() * (radius * 0.72f)
            )
            drawCircle(VolnaColors.CyberCyan, 3.dp.toPx(), northPoint)
        }

        relativeTargetBearingDegrees?.let { bearing ->
            val angle = Math.toRadians((bearing - 90f).toDouble())
            val tip = Offset(
                center.x + cos(angle).toFloat() * radius * 0.66f,
                center.y + sin(angle).toFloat() * radius * 0.66f
            )
            drawLine(
                color = VolnaColors.AlertCrimson,
                start = center,
                end = tip,
                strokeWidth = 5.dp.toPx(),
                cap = StrokeCap.Round
            )
            val sideA = angle + 2.55
            val sideB = angle - 2.55
            drawLine(
                color = VolnaColors.AlertCrimson,
                start = tip,
                end = Offset(
                    tip.x + cos(sideA).toFloat() * 18.dp.toPx(),
                    tip.y + sin(sideA).toFloat() * 18.dp.toPx()
                ),
                strokeWidth = 4.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = VolnaColors.AlertCrimson,
                start = tip,
                end = Offset(
                    tip.x + cos(sideB).toFloat() * 18.dp.toPx(),
                    tip.y + sin(sideB).toFloat() * 18.dp.toPx()
                ),
                strokeWidth = 4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
        drawCircle(color = VolnaColors.TextPrimary, radius = 4.dp.toPx(), center = center)
    }
}

@Composable
fun SosSeekSlider(
    enabled: Boolean,
    onArmed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sliderState = androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableFloatStateOf(0f)
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = if (enabled) "СДВИНЬ ДЛЯ SOS" else "SOS-КООРДИНАТЫ: НУЖЕН ЗАКРЫТЫЙ КАНАЛ",
            color = if (enabled) VolnaColors.AlertCrimson else VolnaColors.TextSecondary,
            style = MaterialTheme.typography.labelMedium
        )
        androidx.compose.material3.Slider(
            value = sliderState.floatValue,
            onValueChange = { value -> sliderState.floatValue = value },
            onValueChangeFinished = {
                if (sliderState.floatValue >= 0.96f) onArmed()
                sliderState.floatValue = 0f
            },
            enabled = enabled,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = VolnaColors.AlertCrimson,
                activeTrackColor = VolnaColors.AlertCrimson,
                inactiveTrackColor = VolnaColors.BorderSubtle
            )
        )
    }
}
