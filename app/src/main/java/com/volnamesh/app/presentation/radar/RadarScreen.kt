package com.volnamesh.app.presentation.radar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.volnamesh.app.presentation.components.TacticalCard
import com.volnamesh.app.presentation.theme.AlertCrimson
import com.volnamesh.app.presentation.theme.CyberCyan
import com.volnamesh.app.presentation.theme.RadarEmerald
import com.volnamesh.app.presentation.theme.TextPrimary
import com.volnamesh.app.presentation.theme.TextSecondary

@Composable
fun RadarScreen(
    state: RadarUiState,
    viewModel: RadarViewModel,
    selectedChannelId: Int,
    hasLocationPermission: Boolean,
    onRequestLocationPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "02 / ОБНАРУЖЕНИЕ И СПАСЕНИЕ",
                color = CyberCyan,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Радар и SOS.",
                color = TextPrimary,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black
            )
        }

        TacticalCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("BLE / СОСЕДНИЕ УЗЛЫ", color = TextPrimary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    "%02d NODES".format(state.discoveredPeers.size),
                    color = RadarEmerald,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium
                )
            }
            RadarCanvas(
                peers = state.discoveredPeers,
                modifier = Modifier.padding(top = 8.dp)
            )
            Text(
                "Позиции точек условные: BLE не сообщает направление. Радиус отражает силу сигнала, RSSI не является точным измерением расстояния.",
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            if (state.discoveredPeers.isEmpty()) {
                Text(
                    "Пока нет обнаруженных узлов. Проверь Bluetooth и разрешение на поиск устройств.",
                    modifier = Modifier.padding(top = 10.dp),
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.discoveredPeers.take(12).forEach { peer ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "NODE ${peer.nodeId.takeLast(6).uppercase()}",
                                    color = TextPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    if (peer.sosBeaconActive) "SOS BEACON ACTIVE" else "BLE DIRECT / 1 HOP",
                                    color = if (peer.sosBeaconActive) AlertCrimson else TextSecondary,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Text(
                                "${peer.rssi} dBm",
                                color = CyberCyan,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }

        TacticalCard {
            Text(
                "OFFLINE COMPASS",
                color = CyberCyan,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            when {
                state.latestSos != null -> OfflineCompass(
                    receivedSos = state.latestSos,
                    distanceMeters = state.targetDistanceMeters,
                    relativeBearingDegrees = state.targetRelativeBearingDegrees
                )
                !state.compassAvailable -> Text(
                    "Датчики компаса недоступны на этом устройстве.",
                    modifier = Modifier.padding(top = 8.dp),
                    color = TextSecondary
                )
                else -> Text(
                    state.deviceAzimuthDegrees?.let {
                        "МАГНИТНЫЙ СЕВЕР: ${it.toInt()}°"
                    } ?: "Ожидание данных акселерометра и магнитометра…",
                    modifier = Modifier.padding(top = 8.dp),
                    color = TextPrimary,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (!hasLocationPermission) {
                OutlinedButton(
                    onClick = onRequestLocationPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                    Text("РАЗРЕШИТЬ GPS ДЛЯ SOS-КОМПАСА")
                }
            } else if (state.localLocation == null) {
                Text(
                    "Ожидаем актуальную GPS-координату. Приём SOS работает и без локального GPS, но стрелка и дистанция пока недоступны.",
                    modifier = Modifier.padding(top = 8.dp),
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text(
                    "GPS FIX • %.5f, %.5f".format(
                        state.localLocation.latitude,
                        state.localLocation.longitude
                    ),
                    modifier = Modifier.padding(top = 8.dp),
                    color = TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        TacticalCard {
            Text(
                "ЭКСТРЕННЫЙ МАЯК",
                color = AlertCrimson,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Свайпни вправо для передачи зашифрованных координат по Mesh. BLE-реклама отправляет только SOS-флаг и ID узла.",
                modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            if (selectedChannelId == 1) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = AlertCrimson.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        "Канал 01 использует общий открытый ключ. AES-GCM защищает пакет от случайной подмены, но не скрывает координаты от участников открытого канала. Выбери закрытый канал для конфиденциальности.",
                        modifier = Modifier.padding(12.dp),
                        color = TextPrimary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            SosSlider(
                enabled = hasLocationPermission && state.localLocation != null,
                busy = state.isSendingSos,
                onConfirm = { viewModel.sendSos(selectedChannelId) },
                modifier = Modifier.padding(top = 10.dp)
            )
            if (state.sosBeaconActive) {
                Text(
                    "BLE SOS-маяк активен до 30 секунд.",
                    modifier = Modifier.padding(top = 8.dp),
                    color = AlertCrimson,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (state.errorMessage != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = AlertCrimson.copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp)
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

        if (state.latestSos != null) {
            OutlinedButton(
                onClick = viewModel::clearLatestSos,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("СКРЫТЬ SOS-КОМПАС")
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
