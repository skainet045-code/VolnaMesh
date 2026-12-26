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
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .clipToBounds()
            .padding(start = 18.dp, top = 14.dp, end = 18.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "РАЦИЯ",
                    style = MaterialTheme.typography.headlineMedium,
                    color = VolnaColors.TextPrimary
                )
                Text(
                    text = "CH-${state.channelId.toString().padStart(2, '0')}  //  MESH VOICE",
                    style = MaterialTheme.typography.labelMedium,
                    color = VolnaColors.CyberCyan
                )
            }
            Text(
                text = state.callSign.ifBlank { "БЕЗ ПОЗЫВНОГО" },
                style = MaterialTheme.typography.labelSmall,
                color = VolnaColors.TextSecondary
            )
        }

        TacticalPanel {
            Column(
                modifier = Modifier.padding(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("КАНАЛ ЭФИРА", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "01–99",
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items((1..99).toList()) { channel ->
                        val selected = state.channelId == channel
                        Surface(
                            onClick = { viewModel.selectChannel(channel) },
                            enabled = !state.isTransmitting,
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) VolnaColors.SignalOrange.copy(alpha = 0.16f) else VolnaColors.SurfaceRaised,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (selected) VolnaColors.SignalOrange else VolnaColors.BorderSubtle
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (channel > 1) {
                                    Icon(
                                        imageVector = Icons.Outlined.Lock,
                                        contentDescription = "Закрытый канал",
                                        tint = if (selected) VolnaColors.SignalOrange else VolnaColors.TextSecondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                Text(
                                    text = channel.toString().padStart(2, '0'),
                                    color = if (selected) VolnaColors.SignalOrange else VolnaColors.TextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
                Text(
                    text = if (state.channelId == 1) {
                        "ОТКРЫТЫЙ КАНАЛ • содержимое доступно участникам канала"
                    } else {
                        "ЗАКРЫТЫЙ КАНАЛ • AES-GCM • ключ выведен из пароля"
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = if (state.channelId == 1) VolnaColors.TextSecondary else VolnaColors.RadarEmerald,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        TacticalPanel {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("МОНИТОР ЭФИРА", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = when {
                            state.isTransmitting -> "TX • ПЕРЕДАЧА"
                            state.isReceiving -> "RX • ПРИЁМ"
                            else -> "ЭФИР СВОБОДЕН"
                        },
                        color = when {
                            state.isTransmitting -> VolnaColors.SignalOrange
                            state.isReceiving -> VolnaColors.RadarEmerald
                            else -> VolnaColors.TextSecondary
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                WaveformCanvas(
                    level = state.audioLevel,
                    active = state.isTransmitting || state.isReceiving
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (state.isTransmitting) "Передача: вы" else
                            state.activeSpeakerId?.let { "В эфире: $it" } ?: "Ожидание передачи",
                        color = VolnaColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "${state.audioLevelDb.toInt()} dB",
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }

        OutlinedButton(
            onClick = viewModel::toggleAudioRoute,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = VolnaColors.CyberCyan)
        ) {
            Text("ВЫХОД ЗВУКА • ${state.audioRouteLabel}")
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val scale by animateFloatAsState(
                targetValue = if (state.isTransmitting) 0.95f else 1f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                label = "ptt-button-scale"
            )
            Box(
                modifier = Modifier
                    .size(220.dp)
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .pointerInput(state.channelId) {
                        detectTapGestures(
                            onPress = {
                                var started = false
                                try {
                                    // Wait for AudioRecord startup before waiting for finger release.
                                    started = viewModel.startPushToTalk()
                                    if (started) {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    val released = tryAwaitRelease()
                                    if (released && started) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                } finally {
                                    // Pointer cancellation must not cancel the matching AudioRecord stop.
                                    if (started) {
                                        withContext(NonCancellable) {
                                            viewModel.stopPushToTalk()
                                        }
                                    }
                                }
                            }
                        )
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
                    val outer = size.minDimension / 2f - 6.dp.toPx()
                    drawCircle(
                        color = VolnaColors.SignalOrange.copy(alpha = if (state.isTransmitting) 0.55f else 0.28f),
                        radius = outer,
                        center = center,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = VolnaColors.SignalOrange.copy(alpha = 0.22f),
                        radius = outer - 10.dp.toPx(),
                        center = center,
                        style = Stroke(width = 1.dp.toPx())
                    )
                    if (state.isTransmitting) {
                        val pulseRadius = outer * (0.62f + pulse * 0.32f)
                        drawCircle(
                            color = VolnaColors.SignalOrange.copy(alpha = (1f - pulse) * 0.42f),
                            radius = pulseRadius,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                        drawCircle(
                            color = VolnaColors.SignalOrange.copy(alpha = 0.10f),
                            radius = outer - 20.dp.toPx(),
                            center = center
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(166.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    VolnaColors.SignalOrange,
                                    VolnaColors.SignalOrange.copy(alpha = 0.78f)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Outlined.Mic,
                            contentDescription = null,
                            tint = VolnaColors.ObsidianBg,
                            modifier = Modifier.size(38.dp)
                        )
                        Text(
                            text = if (state.isTransmitting) "ПЕРЕДАЧА" else "НАЖМИ",
                            color = VolnaColors.ObsidianBg,
                            fontWeight = FontWeight.Black,
                            fontSize = 23.sp
                        )
                        Text(
                            text = if (state.isTransmitting) "ОТПУСТИ ДЛЯ СТОП" else "И ГОВОРИ",
                            color = VolnaColors.ObsidianBg,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            Text(
                text = "УДЕРЖИВАЙ КНОПКУ • ОТПУСТИ ДЛЯ ЗАВЕРШЕНИЯ",
                modifier = Modifier.padding(top = 12.dp),
                color = VolnaColors.TextSecondary,
                style = MaterialTheme.typography.labelSmall
            )
        }

        TacticalPanel {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("ИНТЕРНЕТ-ШЛЮЗ", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = "Необязательно • через публичный MQTT over TLS",
                            color = VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Switch(
                        checked = state.bridgeEnabled,
                        onCheckedChange = viewModel::setBridgeEnabled
                    )
                }
                OutlinedButton(
                    onClick = viewModel::startMeshService,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VolnaColors.CyberCyan)
                ) {
                    Text("ЗАПУСТИТЬ MESH-ЭФИР")
                }
            }
        }

        state.errorMessage?.let { message ->
            MessageBanner(message = message, error = true, onDismiss = viewModel::clearMessages)
        }
        state.infoMessage?.let { message ->
            MessageBanner(message = message, error = false, onDismiss = viewModel::clearMessages)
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
