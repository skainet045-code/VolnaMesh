package com.volnamesh.app.ui.screens.radar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.data.transport.ble.BleDiscoveredPeer
import com.volnamesh.app.ui.components.CompassDial
import com.volnamesh.app.ui.components.RadarSignalDot
import com.volnamesh.app.ui.components.RadarSweepCanvas
import com.volnamesh.app.ui.components.SosSeekSlider
import com.volnamesh.app.ui.components.TacticalPanel
import com.volnamesh.app.ui.screens.radio.RadioViewModel
import com.volnamesh.app.ui.theme.VolnaColors

@Composable
fun RadarScreen(
    radarViewModel: RadarViewModel,
    radioViewModel: RadioViewModel,
    modifier: Modifier = Modifier
) {
    val radar by radarViewModel.uiState.collectAsStateWithLifecycle()
    val radio by radioViewModel.uiState.collectAsStateWithLifecycle()
    var confirmSos by remember { mutableStateOf(false) }

    DisposableEffect(radarViewModel) {
        radarViewModel.startSensors()
        onDispose { radarViewModel.stopSensors() }
    }
    LaunchedEffect(radar.incomingSos?.senderNodeId) {
        if (radar.incomingSos != null) radarViewModel.refreshLocation()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "РАДАР / SOS",
                    style = MaterialTheme.typography.headlineMedium,
                    color = VolnaColors.TextPrimary
                )
                Text(
                    text = "BLE-СКАНЕР • ОФЛАЙН-КОМПАС",
                    style = MaterialTheme.typography.labelMedium,
                    color = VolnaColors.CyberCyan
                )
            }
        }
        item {
            TacticalPanel {
                Column(
                    modifier = Modifier.padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RadarSweepCanvas(
                        peers = radar.nearbyPeers.map {
                            RadarSignalDot(
                                nodeId = it.nodeId,
                                rssiDbm = it.rssiDbm,
                                sosBeaconActive = it.sosBeaconActive
                            )
                        },
                        modifier = Modifier.size(280.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        ScaleMark("БЛИЖЕ", VolnaColors.RadarEmerald)
                        ScaleMark("СРЕДНЕ", VolnaColors.CyberCyan)
                        ScaleMark("ДАЛЬШЕ", VolnaColors.TextSecondary)
                    }
                    Text(
                        text = "Положение точек — визуальная раскладка по уровню RSSI, не реальная дистанция или направление.",
                        modifier = Modifier.padding(horizontal = 18.dp),
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        item {
            TacticalPanel {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("НАЙДЕНО УЗЛОВ", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.weight(1f))
                        Text(
                            radar.nearbyPeers.size.toString().padStart(2, '0'),
                            color = VolnaColors.RadarEmerald,
                            style = MaterialTheme.typography.headlineMedium
                        )
                    }
                    if (radar.nearbyPeers.isEmpty()) {
                        Text(
                            text = "Пока нет обнаруженных узлов. Проверь Bluetooth и разрешение «Устройства поблизости».",
                            color = VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text(
                        text = "BLE nodeId и SOS-маяк пока не подписаны ключом устройства. Это неподтверждённые радиосигналы, а не доказательство личности или реальной тревоги.",
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                    radar.nearbyPeers.take(12).forEach { peer ->
                        PeerRow(peer)
                    }
                }
            }
        }
        item {
            TacticalPanel {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("ОФЛАЙН-КОМПАС", style = MaterialTheme.typography.labelMedium)
                    CompassDial(
                        headingDegrees = radar.headingDegrees,
                        relativeTargetBearingDegrees = radar.relativeBearingDegrees
                    )
                    Text(
                        text = radar.headingDegrees?.let { "АЗИМУТ  ${it.toInt().toString().padStart(3, '0')}°" }
                            ?: "НЕТ ДАННЫХ КОМПАСА",
                        color = VolnaColors.CyberCyan,
                        style = MaterialTheme.typography.labelMedium
                    )
                    radar.incomingSos?.let { incoming ->
                        Text(
                            text = "SOS • УЗЕЛ ${incoming.senderNodeId}",
                            color = VolnaColors.AlertCrimson,
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = radar.distanceToSosMeters?.let { "ДИСТАНЦИЯ  ≈ ${it.toInt()} м" }
                                ?: "ОБНОВИ ГЕОЛОКАЦИЮ ДЛЯ РАСЧЁТА ДИСТАНЦИИ",
                            color = VolnaColors.TextPrimary,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "ТОЧНОСТЬ SOS ±${incoming.accuracyMeters.toInt()} м" +
                                (incoming.estimatedHops?.let { " • HOPS ≈ $it" } ?: ""),
                            color = VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            text = "SOS-пакет проверяется AES-GCM и подписью ключа устройства. BLE-маяк остаётся неподтверждённым радиосигналом и сам по себе не доказывает наличие тревоги.",
                            color = VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = radarViewModel::refreshLocation) {
                                Text("ОБНОВИТЬ GPS")
                            }
                            TextButton(onClick = radarViewModel::dismissIncomingSos) {
                                Text("СКРЫТЬ")
                            }
                        }
                    } ?: Text(
                        text = "Ожидание входящего SOS. Магнитометр и GPS работают без интернета.",
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedButton(
                        onClick = radarViewModel::refreshLocation,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Обновить координаты",
                            maxLines = 2,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
        item {
            TacticalPanel {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("ТРЕВОЖНЫЙ МАЯК", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = "Отправит ваши GPS-координаты всем участникам закрытого канала и по локальному Mesh-эфиру",
                        color = VolnaColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                    SosSeekSlider(
                        enabled = radio.channelId > 1 && !radar.isSendingSos,
                        onArmed = { confirmSos = true }
                    )
                    if (radar.ownSosActive) {
                        Text(
                            text = "SOS-МАЯК ВКЛЮЧЁН",
                            color = VolnaColors.AlertCrimson,
                            style = MaterialTheme.typography.labelLarge
                        )
                        OutlinedButton(
                            onClick = radarViewModel::stopOwnSosBeacon,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("ВЫКЛЮЧИТЬ МАЯК")
                        }
                    }
                    radar.errorMessage?.let { Text(it, color = VolnaColors.AlertCrimson) }
                    radar.infoMessage?.let { Text(it, color = VolnaColors.RadarEmerald) }
                }
            }
        }
    }

    if (confirmSos) {
        AlertDialog(
            onDismissRequest = { confirmSos = false },
            title = { Text("ОТПРАВИТЬ SOS?") },
            text = {
                Text(
                    "Текущая GPS-позиция будет зашифрована ключом закрытого канала CH-${radio.channelId.toString().padStart(2, '0')} и отправлена широковещательно через Mesh."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSos = false
                        radarViewModel.sendSos(radio.channelId)
                    }
                ) { Text("ОТПРАВИТЬ") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSos = false }) { Text("ОТМЕНА") }
            },
            containerColor = VolnaColors.SurfaceCard
        )
    }
}

@Composable
private fun ScaleMark(label: String, tint: androidx.compose.ui.graphics.Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Surface(
            color = tint,
            shape = androidx.compose.foundation.shape.CircleShape,
            modifier = Modifier.size(6.dp)
        ) {}
        Text(label, color = tint, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun PeerRow(peer: BleDiscoveredPeer) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = peer.nodeId.chunked(4).joinToString(" ").uppercase(),
                color = VolnaColors.TextPrimary,
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                text = if (peer.sosBeaconActive) "BLE • SOS МАЯК • НЕ ПОДТВЕРЖДЁН" else "BLE • СИГНАЛ • ID НЕ ПРОВЕРЕН",
                color = if (peer.sosBeaconActive) VolnaColors.AlertCrimson else VolnaColors.TextSecondary,
                style = MaterialTheme.typography.labelSmall
            )
        }
        Text(
            text = "${peer.rssiDbm} dBm",
            color = if (peer.rssiDbm >= -65) VolnaColors.RadarEmerald else VolnaColors.CyberCyan,
            style = MaterialTheme.typography.labelMedium
        )
    }
}
