package com.volnamesh.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volnamesh.app.ui.theme.VolnaColors
import com.volnamesh.app.ui.theme.VolnaIcons
import kotlin.math.max

enum class GlassNavDestination { RADIO, RADAR, CHATS, PROFILE }

@Composable
fun FloatingGlassNavBar(
    selected: GlassNavDestination,
    onSelected: (GlassNavDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth().shadow(18.dp, RoundedCornerShape(32.dp)),
        shape = RoundedCornerShape(32.dp),
        color = VolnaColors.SurfaceGlass,
        tonalElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            Brush.verticalGradient(listOf(VolnaColors.BorderTop, VolnaColors.BorderBottom))
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val destinations = listOf(
                Triple(GlassNavDestination.RADIO, "Рация", VolnaIcons.WalkieTalkie),
                Triple(GlassNavDestination.RADAR, "Радар", VolnaIcons.Radar),
                Triple(GlassNavDestination.CHATS, "Чаты", VolnaIcons.Chats),
                Triple(GlassNavDestination.PROFILE, "Профиль", VolnaIcons.ProfileShield)
            )
            destinations.forEach { (destination, label, icon) ->
                val active = selected == destination
                val scale by animateFloatAsState(
                    targetValue = if (active) 1f else 0.88f,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                    label = "nav-item-scale"
                )
                Column(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(22.dp))
                        .clickable { onSelected(destination) }
                        .background(if (active) VolnaColors.WalkieCyan.copy(alpha = 0.10f) else Color.Transparent)
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = if (active) {
                            if (destination == GlassNavDestination.CHATS || destination == GlassNavDestination.PROFILE)
                                VolnaColors.MessengerEmerald else VolnaColors.WalkieCyan
                        } else VolnaColors.TextSecondary,
                        modifier = Modifier.size(23.dp).then(Modifier).semantics { this.contentDescription = label }
                            .shadow(if (active) 9.dp else 0.dp, CircleShape)
                    )
                    Text(
                        text = label,
                        color = if (active) VolnaColors.TextPrimary else VolnaColors.TextSecondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = VolnaColors.SurfaceGlass,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            Brush.verticalGradient(listOf(VolnaColors.BorderTop, VolnaColors.BorderBottom))
        ),
        tonalElevation = 0.dp
    ) {
        Box(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
fun PttControlButton(
    isTransmitting: Boolean,
    onPressStart: () -> Unit,
    onPressEnd: (released: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "ptt-pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ptt-pulse-scale"
    )
    Box(
        modifier = modifier.size(132.dp).pointerInput(onPressStart, onPressEnd) {
            detectTapGestures(onPress = {
                onPressStart()
                val released = tryAwaitRelease()
                onPressEnd(released)
            })
        }.semantics { contentDescription = if (isTransmitting) "Передача голоса" else "Удерживайте для передачи" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(128.dp)) {
            if (isTransmitting) {
                drawCircle(VolnaColors.WalkieCyan.copy(alpha = 0.13f), radius = size.minDimension * 0.49f * pulse)
                drawCircle(VolnaColors.WalkieCyan.copy(alpha = 0.28f), radius = size.minDimension * 0.40f * pulse)
            }
            drawCircle(Brush.verticalGradient(listOf(VolnaColors.SurfaceElevated, VolnaColors.BackgroundDeep)))
            drawCircle(VolnaColors.WalkieCyan.copy(alpha = 0.72f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
            drawCircle(if (isTransmitting) VolnaColors.WalkieAmber else VolnaColors.WalkieCyan, radius = size.minDimension * 0.31f)
        }
        Text("PTT", color = VolnaColors.BackgroundDeep, fontSize = 20.sp, maxLines = 1)
    }
}

@Composable
fun VoiceMessagePlayer(
    waveform: List<Float>,
    progress: Float,
    isPlaying: Boolean,
    durationLabel: String,
    onTogglePlayback: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(VolnaColors.SurfaceCard).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onTogglePlayback) {
            Icon(
                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (isPlaying) "Пауза" else "Воспроизвести",
                tint = VolnaColors.MessengerEmerald
            )
        }
        Canvas(
            Modifier.weight(1f).height(38.dp).pointerInput(waveform) {
                detectTapGestures { point ->
                    if (size.width > 0) onSeek((point.x / size.width).coerceIn(0f, 1f))
                }
            }
        ) {
            if (waveform.isNotEmpty()) {
                val gap = 3.dp.toPx()
                val barWidth = max(1f, (size.width - gap * (waveform.size - 1)) / waveform.size)
                waveform.forEachIndexed { index, raw ->
                    val height = (raw.coerceIn(0.04f, 1f) * size.height).coerceAtLeast(3.dp.toPx())
                    val x = index * (barWidth + gap) + barWidth / 2f
                    drawLine(
                        color = if (index.toFloat() / waveform.size <= progress.coerceIn(0f, 1f))
                            VolnaColors.MessengerEmerald else VolnaColors.TextMuted,
                        start = androidx.compose.ui.geometry.Offset(x, (size.height - height) / 2f),
                        end = androidx.compose.ui.geometry.Offset(x, (size.height + height) / 2f),
                        strokeWidth = barWidth,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(durationLabel, color = VolnaColors.TextSecondary, fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}
