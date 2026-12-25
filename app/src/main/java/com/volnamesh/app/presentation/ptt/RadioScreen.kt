package com.volnamesh.app.presentation.ptt

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.volnamesh.app.presentation.components.SignalWaveform
import com.volnamesh.app.presentation.components.TacticalCard
import com.volnamesh.app.presentation.theme.AlertCrimson
import com.volnamesh.app.presentation.theme.BorderSubtle
import com.volnamesh.app.presentation.theme.RadarEmerald
import com.volnamesh.app.presentation.theme.SignalOrange
import com.volnamesh.app.presentation.theme.SurfaceCard
import com.volnamesh.app.presentation.theme.TextPrimary
import com.volnamesh.app.presentation.theme.TextSecondary
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

@Composable
fun RadioScreen(
    state: PttUiState,
    viewModel: PttViewModel,
    hasMicrophonePermission: Boolean,
    onRequestMicrophonePermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    var password by rememberSaveable { mutableStateOf("") }
    val haptic = LocalHapticFeedback.current

    DisposableEffect(viewModel) {
        onDispose { viewModel.stopCaptureIfActive() }
    }

    val pendingChannel = state.pendingPasswordChannelId
    if (pendingChannel != null) {
        AlertDialog(
            onDismissRequest = {
                password = ""
                viewModel.dismissPasswordDialog()
            },
            title = { Text("ЗАКРЫТЫЙ КАНАЛ %02d".format(pendingChannel)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Введи общую парольную фразу. Ключ AES-256 будет получен через PBKDF2.")
                    OutlinedTextField(
                        value = password,
                        onValueChange = { value -> password = value.take(128) },
                        singleLine = true,
                        label = { Text("Пароль канала") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    Text(
                        "Не менее 12 символов. Все устройства канала используют одну фразу.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = password.length >= 12,
                    onClick = {
                        viewModel.unlockPendingChannel(password)
                        password = ""
                    }
                ) { Text("ОТКРЫТЬ") }
            },
            dismissButton = {
                TextButton(onClick = {
                    password = ""
                    viewModel.dismissPasswordDialog()
                }) { Text("ОТМЕНА") }
            },
            containerColor = SurfaceCard
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "01 / ТАКТИЧЕСКАЯ РАЦИЯ",
                style = MaterialTheme.typography.labelMedium,
                color = SignalOrange,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Нажми и говори.",
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Black
            )
        }

        TacticalCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("ТЕКУЩИЙ КАНАЛ", color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                    Text(
                        state.channelLabel,
                        color = TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    if (state.selectedChannelId == 1) "ОТКРЫТЫЙ" else "🔒 AES-256",
                    color = if (state.selectedChannelId == 1) CyberToneCyan else RadarEmerald,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                "01–99  /  Mesh-каналы. Это не PMR446 и не передача на 446 МГц.",
                modifier = Modifier.padding(top = 8.dp),
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                if (state.selectedChannelId == 1) {
                    "Открытый канал: общий ключ не скрывает содержимое от участников канала."
                } else {
                    "Закрытый канал: ключ AES-256 выводится из парольной фразы."
                },
                modifier = Modifier.padding(top = 5.dp),
                color = if (state.selectedChannelId == 1) SignalOrange else RadarEmerald,
                style = MaterialTheme.typography.bodySmall
            )
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items((1..99).toList()) { channelId ->
                    val selected = state.selectedChannelId == channelId
                    Surface(
                        onClick = { viewModel.requestChannel(channelId) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) SignalOrange.copy(alpha = 0.18f) else SurfaceCard,
                        border = BorderStroke(
                            1.dp,
                            if (selected) SignalOrange else BorderSubtle
                        )
                    ) {
                        Text(
                            text = "%02d".format(channelId),
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                            color = if (selected) SignalOrange else TextSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        TacticalCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (state.isRecording) "ПЕРЕДАЧА / TX" else if (state.isPlaying) "ПРИЁМ / RX" else "ЭФИР СВОБОДЕН",
                    color = when {
                        state.isRecording -> SignalOrange
                        state.isPlaying -> RadarEmerald
                        else -> TextSecondary
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (state.isRecording) state.audioLevelDb.toInt().toString() + " dB"
                    else if (state.isPlaying) "RX ACTIVE" else "STANDBY",
                    color = TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            SignalWaveform(
                level = state.audioLevel,
                transmitting = state.isRecording,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .padding(top = 8.dp)
            )
            Text(
                when {
                    state.isRecording -> "Передача: ты"
                    state.activeSpeakerId != null -> "В эфире: ${state.activeSpeakerId.takeLast(4).uppercase()}"
                    else -> "Ожидание голосового пакета"
                },
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
        }

        val buttonScale by animateFloatAsState(
            targetValue = if (state.isRecording) 1.045f else 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
            label = "ptt-button-scale"
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(236.dp)
                    .scale(buttonScale)
                    .background(SignalOrange.copy(alpha = if (state.isRecording) 0.10f else 0.035f), CircleShape)
                    .border(1.dp, SignalOrange.copy(alpha = 0.38f), CircleShape)
                    .padding(13.dp)
                    .border(2.dp, SignalOrange.copy(alpha = 0.75f), CircleShape)
                    .padding(12.dp)
                    .background(
                        color = if (state.isRecording) SignalOrange else Color(0xFF21170F),
                        shape = CircleShape
                    )
                    .border(1.dp, SignalOrange, CircleShape)
                    .pointerInput(state.selectedChannelId, hasMicrophonePermission) {
                        detectTapGestures(
                            onPress = {
                                var started = false
                                if (hasMicrophonePermission) {
                                    started = viewModel.beginPushToTalk()
                                    if (started) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                } else {
                                    onRequestMicrophonePermission()
                                }
                                try {
                                    val released = tryAwaitRelease()
                                    if (started && released) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                } finally {
                                    if (started) {
                                        // Pointer cancellation (navigation, gesture interruption, Activity stop)
                                        // must never leave the microphone capture running.
                                        withContext(NonCancellable) {
                                            viewModel.endPushToTalk()
                                        }
                                    }
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (state.isRecording) "TX" else "PTT",
                        style = MaterialTheme.typography.displaySmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        if (state.isRecording) "ОТПУСТИ" else "УДЕРЖИВАЙ",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Text(
            text = if (hasMicrophonePermission) {
                "Удерживай кнопку во время речи. Передача остановится при отпускании."
            } else {
                "Нажми кнопку, чтобы запросить доступ к микрофону."
            },
            modifier = Modifier.fillMaxWidth(),
            color = TextSecondary,
            style = MaterialTheme.typography.bodySmall
        )

        TacticalCard {
            Text(
                "ТРАНСПОРТ И ЭНЕРГИЯ",
                color = TextSecondary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Интернет-шлюз MQTT", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (state.bridgeActive) "TLS-мост подключён"
                        else if (state.bridgeRequested) "Ожидает доступный интернет" else "Отключён пользователем",
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(
                    checked = state.bridgeRequested,
                    onCheckedChange = viewModel::setInternetBridgeEnabled
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("BLE Long Range", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (state.codedPhySupported && state.extendedAdvertisingSupported) {
                            "Coded PHY доступен • ${state.actualPhy}"
                        } else {
                            "Legacy fallback • ${state.actualPhy}"
                        },
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(
                    checked = state.longRangeEnabled,
                    onCheckedChange = viewModel::setLongRangeEnabled
                )
            }
            Text(
                "BLE: ${state.bleStatus.name}  •  Wi-Fi Direct: ${state.wifiStatus.name}",
                modifier = Modifier.padding(top = 10.dp),
                color = TextSecondary,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall
            )
            Text(
                "TX_POWER_HIGH и Coded PHY — запрос контроллеру, а не гарантия дальности.",
                modifier = Modifier.padding(top = 10.dp),
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (state.errorMessage != null) {
            Surface(
                color = AlertCrimson.copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, AlertCrimson.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        state.errorMessage,
                        modifier = Modifier.weight(1f),
                        color = TextPrimary,
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = viewModel::clearError) { Text("OK") }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

private val CyberToneCyan = Color(0xFF00D2FF)
