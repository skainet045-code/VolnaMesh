package com.volnamesh.app.ui.screens.radar

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.provider.Settings
import android.os.Build
import android.location.Location
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Switch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import com.volnamesh.app.data.transport.wifi.WifiDirectPeer
import com.volnamesh.app.service.MeshForegroundService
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
    val context = LocalContext.current
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            ContextCompat.startForegroundService(
                context,
                MeshForegroundService.createStartIntent(context, includeLocation = true)
            )
            radarViewModel.startGroupSharing(radio.channelId)
        } else {
            radarViewModel.startGroupSharing(radio.channelId)
        }
    }
    val wifiPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.values.all { it }
        if (granted) {
            ContextCompat.startForegroundService(context, MeshForegroundService.createStartIntent(context))
            radarViewModel.discoverWifiPeers()
        } else {
            radarViewModel.clearWifiActionMessage()
        }
    }
    val batteryBeaconPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            ContextCompat.startForegroundService(
                context,
                MeshForegroundService.createStartIntent(context, includeBatteryLocation = true)
            )
            radarViewModel.setBatteryBeaconEnabled(true)
        } else {
            radarViewModel.setBatteryBeaconEnabled(false)
        }
    }

    DisposableEffect(radarViewModel) {
        radarViewModel.startSensors()
        onDispose { radarViewModel.stopSensors() }
    }
    LaunchedEffect(radio.channelId) {
        radarViewModel.setGroupChannel(radio.channelId)
    }
    LaunchedEffect(radar.groupMapMode) {
        if (radar.groupMapMode) radarViewModel.refreshLocation()
    }
    LaunchedEffect(radar.incomingSos?.senderNodeId, radar.incomingSos?.receivedAtEpochMillis) {
        if (radar.incomingSos != null) radarViewModel.refreshLocation()
    }


    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        item {
            TacticalPanel {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "РАДАР / SOS",
                            style = MaterialTheme.typography.titleLarge,
                            color = VolnaColors.TextPrimary
                        )
                        Text(
                            text = "BLE • WI-FI DIRECT • ОФЛАЙН-КОМПАС",
                            style = MaterialTheme.typography.labelSmall,
                            color = VolnaColors.CyberCyan
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = VolnaColors.RadarEmerald.copy(alpha = 0.12f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, VolnaColors.RadarEmerald.copy(alpha = 0.28f))
                    ) {
                        Text(
                            "СКАНЕР",
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            color = VolnaColors.RadarEmerald,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }
        item {
            RadioStatusCard(
                bluetoothEnabled = radar.bluetoothEnabled,
                bleActive = radar.bleTransportStatus != com.volnamesh.app.domain.transport.TransportStatus.STOPPED && radar.bleTransportStatus != com.volnamesh.app.domain.transport.TransportStatus.FAILED,
                longRange = radar.bleLongRange,
                wifiEnabled = radar.wifiP2pEnabled,
                wifiGroupFormed = radar.wifiGroupFormed,
                wifiConnected = radar.wifiTransportStatus == com.volnamesh.app.domain.transport.TransportStatus.CONNECTED,
                wifiPeerCount = radar.wifiConnectedCount,
                mqttStatus = radar.mqttTransportStatus,
                mqttError = radar.mqttDiagnosticMessage,
                bleError = radar.bleDiagnosticMessage,
                wifiError = radar.wifiDiagnosticMessage,
                onEnableBluetooth = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                onEnableWifi = { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                onDiscoverWifi = {
                    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION
                    if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) {
                        ContextCompat.startForegroundService(context, MeshForegroundService.createStartIntent(context))
                        radarViewModel.discoverWifiPeers()
                    } else {
                        wifiPermissionLauncher.launch(arrayOf(permission))
                    }
                }
            )
        }
        item {
            TacticalPanel {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("ГРУППОВАЯ ГЕОПОЗИЦИЯ", style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Делиться геопозицией с каналом")
                            Text(
                                if (radio.channelId == 1) "Выбери закрытый канал 02–99: ключ CH-01 публичный и не защищает координаты от посторонних." else "Координаты шифруются ключом закрытого канала CH-${radio.channelId.toString().padStart(2, '0')}. Интервал до 20 секунд или смещение от 15 м.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VolnaColors.TextSecondary
                            )
                        }
                        Switch(
                            enabled = radio.channelId > 1 || radar.sharingLocation,
                            checked = radar.sharingLocation,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    if (fine || coarse) {
                                        ContextCompat.startForegroundService(
                                            context,
                                            MeshForegroundService.createStartIntent(context, includeLocation = true)
                                        )
                                        radarViewModel.startGroupSharing(radio.channelId)
                                    }
                                    else locationPermissionLauncher.launch(arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    ))
                                } else {
                                    radarViewModel.stopGroupSharing()
                                    if (MeshForegroundService.isRunning) {
                                        context.startService(MeshForegroundService.createStopLocationIntent(context))
                                    }
                                }
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Контроль разряда (Маяк 5%)")
                            Text(
                                "Авто-SOS при 5% или ниже без зарядки; повторно включится после зарядки до 10%.",
                                style = MaterialTheme.typography.bodySmall,
                                color = VolnaColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = radar.batteryBeaconEnabled,
                            onCheckedChange = { enabled ->
                                if (!enabled) {
                                    radarViewModel.setBatteryBeaconEnabled(false)
                                    if (MeshForegroundService.isRunning) {
                                        context.startService(MeshForegroundService.createStopBatteryLocationIntent(context))
                                    }
                                } else {
                                    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                    if (fine || coarse) {
                                        ContextCompat.startForegroundService(
                                            context,
                                            MeshForegroundService.createStartIntent(context, includeBatteryLocation = true)
                                        )
                                        radarViewModel.setBatteryBeaconEnabled(true)
                                    } else {
                                        batteryBeaconPermissionLauncher.launch(arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION
                                        ))
                                    }
                                }
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { radarViewModel.setGroupMapMode(false) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (!radar.groupMapMode) "● РАДАР" else "РАДАР",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        OutlinedButton(
                            onClick = { radarViewModel.setGroupMapMode(true) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (radar.groupMapMode) "● КАРТА ГРУППЫ" else "КАРТА ГРУППЫ",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    if (radar.groupMapMode) {
                        GroupMapView(
                            localLocation = radar.localLocation,
                            members = radar.groupMembers,
                            modifier = Modifier.fillMaxWidth().height(300.dp)
                        )
                        Text(
                            "Картографические данные © OpenStreetMap contributors. Просмотренные тайлы кэшируются устройством; для полностью офлайн-работы нужный район необходимо заранее открыть при наличии сети.",
                            style = MaterialTheme.typography.labelSmall,
                            color = VolnaColors.TextSecondary
                        )
                    } else {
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
                    }
                    if (radar.groupMembers.isEmpty()) {
                        Text("Нет свежих координат участников группы.", color = VolnaColors.TextSecondary)
                    } else {
                        radar.groupMembers.forEach { member ->
                            GroupMemberRow(member, radar.localLocation)
                        }
                    }
                }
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
                    val discoveredCount = radar.nearbyPeers.size + radar.wifiPeers.size
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("НАЙДЕНО УЗЛОВ", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.weight(1f))
                        Text(discoveredCount.toString().padStart(2, '0'), color = VolnaColors.RadarEmerald, style = MaterialTheme.typography.headlineMedium)
                    }
                    if (discoveredCount == 0) {
                        Text("Пока рядом не обнаружено устройств. Убедитесь, что на обоих телефонах включены Bluetooth и Wi-Fi.", color = VolnaColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                    }
                    radar.nearbyPeers.forEach { peer -> PeerRow(peer) }
                    radar.wifiPeers.forEach { peer -> WifiPeerRow(peer) { radarViewModel.connectWifiPeer(peer.address) } }
                    radar.wifiActionMessage?.let { Text(it, color = VolnaColors.CyberCyan, style = MaterialTheme.typography.bodySmall) }
                    if (discoveredCount == 0) OfflineConnectionHelp()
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
private fun RadioStatusCard(
    bluetoothEnabled: Boolean, bleActive: Boolean, longRange: Boolean,
    wifiEnabled: Boolean, wifiGroupFormed: Boolean, wifiConnected: Boolean, wifiPeerCount: Int,
    mqttStatus: com.volnamesh.app.domain.transport.TransportStatus, mqttError: String?,
    bleError: String?, wifiError: String?,
    onEnableBluetooth: () -> Unit, onEnableWifi: () -> Unit, onDiscoverWifi: () -> Unit
) {
    TacticalPanel {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("СОСТОЯНИЕ РАДИОМОДУЛЕЙ", style = MaterialTheme.typography.labelLarge, color = VolnaColors.CyberCyan)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Bluetooth LE • Маяк и Mesh", style = MaterialTheme.typography.titleSmall, color = VolnaColors.TextPrimary)
                    Text(when { !bluetoothEnabled -> "Выключен Bluetooth"; bleActive -> "Активен • Поиск узлов"; else -> "Bluetooth включён • Mesh ожидает запуска" }, color = if (bluetoothEnabled && bleActive) VolnaColors.RadarEmerald else VolnaColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    Text(if (longRange) "Режим: Long Range" else "Режим: Стандарт", color = VolnaColors.CyberCyan, style = MaterialTheme.typography.labelSmall)
                    bleError?.let { Text("Причина BLE: $it", color = VolnaColors.AlertCrimson, style = MaterialTheme.typography.bodySmall) }
                }
                if (!bluetoothEnabled) OutlinedButton(onClick = onEnableBluetooth) { Text("Включить") } else Text("BLE", color = VolnaColors.RadarEmerald, style = MaterialTheme.typography.labelLarge)
            }
            HorizontalDivider(color = VolnaColors.BorderSubtle)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Wi-Fi Direct • Голос и Фото P2P", style = MaterialTheme.typography.titleSmall, color = VolnaColors.TextPrimary)
                Text(when { !wifiEnabled -> "Выключен Wi-Fi"; wifiConnected -> "Подключено: ${wifiPeerCount.coerceAtLeast(1)} устр."; wifiGroupFormed -> "Группа создана"; else -> "Поиск пиров..." }, color = if (wifiConnected || wifiGroupFormed) VolnaColors.RadarEmerald else VolnaColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                wifiError?.let { Text("Причина Wi-Fi Direct: $it", color = VolnaColors.AlertCrimson, style = MaterialTheme.typography.bodySmall) }
            }
            if (!wifiEnabled) OutlinedButton(onClick = onEnableWifi, modifier = Modifier.fillMaxWidth()) { Text("Включить Wi-Fi") }
            OutlinedButton(onClick = onDiscoverWifi, modifier = Modifier.fillMaxWidth()) { Text("Найти по Wi-Fi Direct") }
            HorizontalDivider(color = VolnaColors.TextSecondary.copy(alpha = 0.25f))
            Text("Интернет-мост MQTT", style = MaterialTheme.typography.titleSmall, color = VolnaColors.TextPrimary)
            Text(
                when (mqttStatus) {
                    com.volnamesh.app.domain.transport.TransportStatus.CONNECTED -> "Подключён к брокеру"
                    com.volnamesh.app.domain.transport.TransportStatus.CONNECTING -> "Подключение к брокерам…"
                    com.volnamesh.app.domain.transport.TransportStatus.DEGRADED -> "Нет соединения • повторяем попытки"
                    com.volnamesh.app.domain.transport.TransportStatus.FAILED -> "Ошибка подключения"
                    com.volnamesh.app.domain.transport.TransportStatus.STOPPED -> "Отключён настройкой или режимом энергосбережения"
                },
                color = if (mqttStatus == com.volnamesh.app.domain.transport.TransportStatus.CONNECTED) VolnaColors.RadarEmerald else VolnaColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            mqttError?.let {
                Text("Причина: $it", color = VolnaColors.AlertCrimson, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun WifiPeerRow(peer: WifiDirectPeer, onConnect: () -> Unit) {
    TacticalPanel {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(peer.name.ifBlank { "Устройство Wi-Fi Direct" }, style = MaterialTheme.typography.titleSmall, color = VolnaColors.TextPrimary)
                Surface(color = VolnaColors.CyberCyan.copy(alpha = 0.14f), shape = RoundedCornerShape(6.dp)) {
                    Text("Wi-Fi P2P", modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = VolnaColors.CyberCyan)
                }
                Text("RSSI и дистанция не предоставляются Android • Прямой контакт • 0 прыжков", style = MaterialTheme.typography.bodySmall, color = VolnaColors.TextSecondary)
            }
            Button(onClick = onConnect, enabled = peer.status != android.net.wifi.p2p.WifiP2pDevice.CONNECTED) { Text(if (peer.status == android.net.wifi.p2p.WifiP2pDevice.CONNECTED) "Связано" else "Соединить") }
        }
    }
}

@Composable
private fun OfflineConnectionHelp() {
    var expanded by remember { mutableStateOf(false) }
    TacticalPanel {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Как связаться без интернета  ▴" else "Как связаться без интернета  ▾") }
            if (expanded) {
                Text(
                    """1. Включите Bluetooth и Wi-Fi на обоих телефонах (подключаться к роутеру не нужно).
2. Выберите один номер канала (например, 01) или введите одинаковый пароль закрытого канала.
3. Телефоны найдут друг друга автоматически по Bluetooth или нажмите «Найти по Wi-Fi Direct» для прямой связи. Дальность зависит от устройств, помех и условий; 200 м не гарантируются.""",
                    style = MaterialTheme.typography.bodySmall, color = VolnaColors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun PeerRow(peer: BleDiscoveredPeer) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = peer.nodeId.chunked(4).joinToString(" ").uppercase(), color = VolnaColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Surface(color = VolnaColors.RadarEmerald.copy(alpha = 0.14f), shape = RoundedCornerShape(6.dp)) {
                    Text("BLE", modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = VolnaColors.RadarEmerald)
                }
                Text(if (peer.sosBeaconActive) "SOS МАЯК • НЕ ПОДТВЕРЖДЁН" else "Прямой контакт", color = if (peer.sosBeaconActive) VolnaColors.AlertCrimson else VolnaColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text(
            text = "${peer.rssiDbm} dBm • дистанция не определяется",
            color = if (peer.rssiDbm >= -65) VolnaColors.RadarEmerald else VolnaColors.CyberCyan,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun GroupMapView(
    localLocation: Location?,
    members: List<GroupLocationMember>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var hasCenteredMap by remember { mutableStateOf(false) }
    val mapView = remember {
        val baseDirectory = context.getExternalFilesDir(null) ?: context.filesDir
        val base = File(baseDirectory, "osmdroid").apply { mkdirs() }
        val tiles = File(base, "tiles").apply { mkdirs() }
        Configuration.getInstance().apply {
            userAgentValue = context.packageName
            osmdroidBasePath = base
            osmdroidTileCache = tiles
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(13.0)
            onResume()
        }
    }
    DisposableEffect(mapView) {
        onDispose {
            mapView.onPause()
            mapView.onDetach()
        }
    }
    AndroidView(
        factory = { mapView },
        modifier = modifier,
        update = { map ->
            map.overlays.clear()
            localLocation?.let { location ->
                val marker = Marker(map).apply {
                    position = GeoPoint(location.latitude, location.longitude)
                    title = "МОЁ УСТРОЙСТВО"
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                }
                map.overlays.add(marker)
            }
            members.forEach { member ->
                map.overlays.add(
                    Marker(map).apply {
                        position = GeoPoint(member.latitude, member.longitude)
                        val distance = localLocation?.let { own ->
                            val result = FloatArray(1)
                            Location.distanceBetween(
                                own.latitude, own.longitude,
                                member.latitude, member.longitude,
                                result
                            )
                            result[0]
                        }
                        val distanceLabel = distance?.let {
                            if (it >= 1_000f) String.format(java.util.Locale.getDefault(), "%.1f км", it / 1_000f)
                            else "${it.toInt()} м"
                        } ?: "дистанция неизвестна"
                        title = "${member.senderNodeId} • ${distanceLabel}"
                        snippet = "${member.speedKmh.toInt()} км/ч • ${member.batteryPercent}% • ${secondsAgo(member.timestampEpochMillis)} сек. назад"
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    }
                )
            }
            val center = localLocation?.let { GeoPoint(it.latitude, it.longitude) }
                ?: members.firstOrNull()?.let { GeoPoint(it.latitude, it.longitude) }
            if (center != null && !hasCenteredMap) {
                map.controller.setCenter(center)
                hasCenteredMap = true
            }
            map.invalidate()
        }
    )
}

@Composable
private fun GroupMemberRow(member: GroupLocationMember, ownLocation: Location?) {
    val distance = ownLocation?.let {
        val result = FloatArray(1)
        Location.distanceBetween(
            it.latitude, it.longitude,
            member.latitude, member.longitude,
            result
        )
        result[0]
    }
    val distanceLabel = distance?.let {
        if (it >= 1_000f) String.format(java.util.Locale.getDefault(), "%.1f км", it / 1_000f)
        else "${it.toInt()} м"
    } ?: "расстояние неизвестно"
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = VolnaColors.SurfaceDeep,
        border = androidx.compose.foundation.BorderStroke(1.dp, VolnaColors.BorderSubtle)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(member.senderNodeId, style = MaterialTheme.typography.labelMedium, color = VolnaColors.TextPrimary)
                Text(
                    "${distanceLabel} • ${member.speedKmh.toInt()} км/ч • батарея ${member.batteryPercent}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = VolnaColors.TextSecondary
                )
            }
            Surface(color = VolnaColors.CyberCyan.copy(alpha = 0.12f), shape = RoundedCornerShape(8.dp)) {
                Text(
                    "${secondsAgo(member.timestampEpochMillis)} сек.",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = VolnaColors.CyberCyan
                )
            }
        }
    }
}

private fun secondsAgo(timestampEpochMillis: Long): Long =
    ((System.currentTimeMillis() - timestampEpochMillis).coerceAtLeast(0L)) / 1_000L

