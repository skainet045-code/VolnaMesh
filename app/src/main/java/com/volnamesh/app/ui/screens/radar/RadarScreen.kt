package com.volnamesh.app.ui.screens.radar

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
    LaunchedEffect(radar.incomingSos?.senderNodeId, radar.incomingSos?.receivedAtEpochMillis) {
        if (radar.incomingSos != null) {
            val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 80) }.getOrNull()
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 500)
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            runCatching {
                vibrator?.vibrate(VibrationEffect.createOneShot(450L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
            kotlinx.coroutines.delay(550L)
            tone?.release()
        }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { radarViewModel.setGroupMapMode(false) }) {
                            Text(if (!radar.groupMapMode) "● ТАКТИЧЕСКИЙ РАДАР" else "ТАКТИЧЕСКИЙ РАДАР")
                        }
                        OutlinedButton(onClick = { radarViewModel.setGroupMapMode(true) }) {
                            Text(if (radar.groupMapMode) "● КАРТА ГРУППЫ" else "КАРТА ГРУППЫ")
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
                        text = "Здесь отображаются пользователи ВолнаMesh поблизости (по Bluetooth и Wi-Fi). Нажмите на узел, чтобы написать лично",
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
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(member.senderNodeId, style = MaterialTheme.typography.labelMedium)
            Text(
                "${distanceLabel} • ${member.speedKmh.toInt()} км/ч • батарея ${member.batteryPercent}%",
                style = MaterialTheme.typography.bodySmall,
                color = VolnaColors.TextSecondary
            )
        }
        Text("${secondsAgo(member.timestampEpochMillis)} сек.", style = MaterialTheme.typography.labelSmall)
    }
}

private fun secondsAgo(timestampEpochMillis: Long): Long =
    ((System.currentTimeMillis() - timestampEpochMillis).coerceAtLeast(0L)) / 1_000L

