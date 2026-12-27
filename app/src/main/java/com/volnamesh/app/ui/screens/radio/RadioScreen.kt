package com.volnamesh.app.ui.screens.radio

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.ui.components.TacticalPanel
import com.volnamesh.app.ui.components.WaveformCanvas
import com.volnamesh.app.ui.theme.VolnaColors

@Composable
fun RadioScreen(
    viewModel: RadioViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val pulseTransition = rememberInfiniteTransition(label = "ptt-pulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ptt-pulse-progress"
    )

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TacticalPanel {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("РАЦИЯ", style = MaterialTheme.typography.titleLarge, color = VolnaColors.TextPrimary)
                    Text(
                        "CH-${state.channelId.toString().padStart(2, '0')} • MESH VOICE",
                        style = MaterialTheme.typography.labelSmall,
                        color = VolnaColors.CyberCyan
                    )
                }
                Surface(
                    color = VolnaColors.SurfaceRaised,
                    shape = RoundedCornerShape(50),
                    border = androidx.compose.foundation.BorderStroke(1.dp, VolnaColors.BorderSubtle)
                ) {
                    Text(
                        state.callSign.ifBlank { "БЕЗ ПОЗЫВНОГО" },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = VolnaColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items((1..99).toList()) { channel ->
                val selected = state.channelId == channel
                Surface(
                    onClick = { viewModel.selectChannel(channel) },
                    enabled = !state.isTransmitting,
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) VolnaColors.CyberCyan.copy(alpha = 0.16f) else VolnaColors.SurfaceRaised,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (selected) VolnaColors.CyberCyan else VolnaColors.BorderSubtle
                    )
                ) {
                    Text(
                        channel.toString().padStart(2, '0'),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        color = if (selected) VolnaColors.CyberCyan else VolnaColors.TextSecondary,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }

        TacticalPanel {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("〰", color = VolnaColors.CyberCyan)
                    Text(
                        text = when {
                            state.isTransmitting -> "В ЭФИРЕ: ВЫ"
                            state.isReceiving -> "В ЭФИРЕ: ${state.activeSpeakerId ?: "УЧАСТНИК"}"
                            else -> "ЭФИР СВОБОДЕН"
                        },
                        modifier = Modifier.padding(start = 8.dp),
                        color = if (state.isTransmitting) VolnaColors.Brass else VolnaColors.RadarEmerald,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${state.audioLevelDb.toInt()} dB",
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                WaveformCanvas(
                    level = state.audioLevel,
                    active = state.isTransmitting || state.isReceiving,
                    modifier = Modifier.height(34.dp)
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val buttonSize = minOf(maxHeight * 0.78f, maxWidth * 0.72f, 232.dp).coerceAtLeast(150.dp)
            val innerSize = buttonSize * 0.76f
            val scale by animateFloatAsState(
                targetValue = if (state.isTransmitting) 0.95f else 1f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                label = "ptt-button-scale"
            )
            Box(
                modifier = Modifier
                    .size(buttonSize)
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .pointerInput(state.channelId) {
                        detectTapGestures(onPress = {
                            var started = false
                            try {
                                started = viewModel.startPushToTalk()
                                if (started) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val released = tryAwaitRelease()
                                if (released && started) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } finally {
                                if (started) withContext(NonCancellable) { viewModel.stopPushToTalk() }
                            }
                        })
                    }
                    .semantics {
                        contentDescription = "Нажми и удерживай для передачи голоса"
                        role = Role.Button
                        onClick(label = "Переключить передачу") {
                            coroutineScope.launch {
                                if (state.isTransmitting) viewModel.stopPushToTalk()
                                else viewModel.startPushToTalk()
                            }
                            true
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                    val outer = size.minDimension / 2f - 5.dp.toPx()
                    drawCircle(
                        color = VolnaColors.CyberCyan.copy(alpha = if (state.isTransmitting) 0.72f else 0.30f),
                        radius = outer,
                        center = center,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = VolnaColors.Brass.copy(alpha = 0.20f),
                        radius = outer - 10.dp.toPx(),
                        center = center,
                        style = Stroke(width = 1.dp.toPx())
                    )
                    if (state.isTransmitting) {
                        drawCircle(
                            color = VolnaColors.Brass.copy(alpha = (1f - pulse) * 0.42f),
                            radius = outer * (0.62f + pulse * 0.32f),
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
                Box(
                    modifier = Modifier.size(innerSize).clip(CircleShape).background(
                        Brush.verticalGradient(
                            listOf(VolnaColors.Brass, VolnaColors.CyberCyan)
                        )
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.Mic,
                            contentDescription = null,
                            tint = VolnaColors.ObsidianBg,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            if (state.isTransmitting) "ПЕРЕДАЧА" else "НАЖМИ",
                            color = VolnaColors.ObsidianBg,
                            fontWeight = FontWeight.Black,
                            fontSize = 21.sp
                        )
                        Text(
                            if (state.isTransmitting) "ОТПУСТИ" else "И ГОВОРИ",
                            color = VolnaColors.ObsidianBg,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = viewModel::toggleAudioRoute,
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 10.dp)
            ) {
                Text(
                    when {
                        state.audioRouteLabel.contains("динамик", ignoreCase = true) -> "Динамик"
                        state.audioRouteLabel.contains("гарнитура", ignoreCase = true) -> "Гарнитура"
                        else -> "Автовыбор"
                    },
                    maxLines = 1,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            Button(
                onClick = {
                    if (state.meshServiceRunning) viewModel.stopMeshService()
                    else viewModel.startMeshService()
                },
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 10.dp)
            ) {
                Text(if (state.meshServiceRunning) "Остановить эфир" else "Запустить эфир", maxLines = 1)
            }
        }

        state.errorMessage?.let {
            Text(it, color = VolnaColors.AlertCrimson, style = MaterialTheme.typography.labelSmall, maxLines = 2)
        }
        state.infoMessage?.let {
            Text(it, color = VolnaColors.RadarEmerald, style = MaterialTheme.typography.labelSmall, maxLines = 2)
        }
    }

    if (state.passwordDialogVisible) {
        PasswordDialog(
            channelId = state.pendingChannelId ?: 0,
            errorMessage = state.errorMessage,
            onDismiss = viewModel::dismissPasswordDialog,
            onUnlock = viewModel::unlockChannel
        )
    }
}

@Composable
private fun PasswordDialog(
    channelId: Int,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onUnlock: (String) -> Unit
) {
    var password by remember(channelId) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ЗАКРЫТЫЙ КАНАЛ ${channelId.toString().padStart(2, '0')}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Введи пароль канала. Пароль хранится локально в зашифрованном виде.")
                TextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text("Пароль, минимум 12 символов") }
                )
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.length >= 12,
                onClick = { onUnlock(password) }
            ) { Text("РАЗБЛОКИРОВАТЬ") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("ОТМЕНА") }
        },
        containerColor = VolnaColors.SurfaceCard
    )
}

@Composable
private fun MessageBanner(
    message: String,
    error: Boolean,
    onDismiss: () -> Unit
) {
    Surface(
        color = if (error) VolnaColors.AlertCrimson.copy(alpha = 0.12f) else VolnaColors.RadarEmerald.copy(alpha = 0.10f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                modifier = Modifier.weight(1f),
                color = if (error) VolnaColors.AlertCrimson else VolnaColors.RadarEmerald,
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(onClick = onDismiss) { Text("×") }
        }
    }
}
