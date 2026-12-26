package com.volnamesh.app.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.volnamesh.app.service.MeshForegroundService
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.volnamesh.app.util.ApkSharer
import com.volnamesh.app.core.power.PowerProfile

@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onOpenBatterySettings: () -> Unit,
    onProfileSaved: () -> Unit,
    selectedPowerProfile: PowerProfile,
    effectivePowerProfile: PowerProfile,
    powerProfileAutomatic: Boolean,
    onPowerProfileChange: (PowerProfile) -> Unit,
    volumePttEnabled: Boolean,
    onVolumePttEnabledChange: (Boolean) -> Unit,
    audioRouteLabel: String,
    onToggleAudioRoute: () -> Unit,
    onOpenAutostartSettings: () -> Unit,
    batteryOptimizationGuidance: String,
    longRangeEnabled: Boolean,
    codedPhySupported: Boolean,
    actualPhy: String,
    longRangeControlEnabled: Boolean,
    onLongRangeChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val batteryLocationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            ContextCompat.startForegroundService(
                context,
                MeshForegroundService.createStartIntent(context, includeBatteryLocation = true)
            )
            viewModel.setBatteryBeaconEnabled(true)
        } else {
            viewModel.setBatteryBeaconEnabled(false)
            viewModel.reportError("Для автоматического SOS с координатами разрешите доступ к геопозиции.")
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel) { viewModel.refreshBatteryOptimizationStatus() }
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshBatteryOptimizationStatus()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("ПРОФИЛЬ И ЭФИР", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = state.callSign,
            onValueChange = viewModel::updateCallSign,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Позывной") },
            singleLine = true
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                viewModel.saveCallSign()
                onProfileSaved()
            }) { Text("Сохранить") }
            if (state.saved) Text("Сохранено")
        }
        Text("ID УЗЛА", style = MaterialTheme.typography.labelSmall)
        Text(state.nodeId, style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Интернет-мост (Bridge Mode)", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Передавать Mesh-пакеты через MQTT over TLS (порт 8883), когда Интернет доступен",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(
                checked = state.bridgeEnabled,
                onCheckedChange = viewModel::setBridgeEnabled
            )
        }
        Text(
            "Когда у вас есть интернет, телефон автоматически помогает передавать сообщения друзей без сети в общий канал. Соединение с брокером защищено TLS, а содержимое сообщений — AES-256-GCM. Публичный брокер всё ещё видит сетевые метаданные.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text("ПЕРЕДАТЬ ПРИЛОЖЕНИЕ БЕЗ ИНТЕРНЕТА", style = MaterialTheme.typography.titleMedium)
        Button(
            onClick = { shareInstalledApk(context) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Отправить APK по Bluetooth / Nearby") }
        Button(
            onClick = viewModel::startLocalApkShare,
            enabled = !state.sharing,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (state.sharing) "Запуск сервера…" else "Раздать по локальному Wi-Fi (QR)") }
        state.shareUrl?.let { url ->
            QrCode(url, Modifier.size(220.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(8.dp))
            Text(url, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = viewModel::stopLocalApkShare) { Text("Остановить сервер") }
        }
        Text("УПРАВЛЕНИЕ РАЦИЕЙ", style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Аппаратная тангента", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Использовать кнопки громкости как тангенту рации (PTT)",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(
                checked = volumePttEnabled,
                onCheckedChange = onVolumePttEnabledChange
            )
        }
        Text(
            "Кнопки громкости работают как PTT, пока приложение открыто. Кнопки гарнитуры поддерживаются через медиасессию фоновой службы.",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedButton(onClick = onToggleAudioRoute, modifier = Modifier.fillMaxWidth()) {
            Text("ВЫХОД ЗВУКА • $audioRouteLabel")
        }

        Text("ДАЛЬНОБОЙ", style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Режим увеличенной дальности BLE", style = MaterialTheme.typography.bodyMedium)
                Text(
                    when {
                        !longRangeControlEnabled -> "Радиорежим управляется профилем энергопотребления"
                        longRangeEnabled && codedPhySupported -> "Поддерживается вашим смартфоном (увеличенная дальность Bluetooth 5.0+)"
                        longRangeEnabled -> "Работает в стандартном режиме Bluetooth"
                        else -> "Стандартный режим BLE"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(
                checked = longRangeEnabled,
                onCheckedChange = onLongRangeChange,
                enabled = longRangeControlEnabled
            )
        }

        Text("ЭНЕРГОПОТРЕБЛЕНИЕ", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PowerProfileChoice("Турбо", PowerProfile.TURBO, selectedPowerProfile, Modifier.weight(1f), onPowerProfileChange)
            PowerProfileChoice("Баланс", PowerProfile.BALANCED, selectedPowerProfile, Modifier.weight(1f), onPowerProfileChange)
            PowerProfileChoice("Выживание", PowerProfile.SURVIVAL, selectedPowerProfile, Modifier.weight(1f), onPowerProfileChange)
        }
        Text(
            when {
                powerProfileAutomatic -> "Сейчас активно «Выживание» автоматически: заряд ниже 20% или Android сообщил о низком заряде. Выбранный профиль сохранён."
                effectivePowerProfile == PowerProfile.SURVIVAL -> "Выживание выбрано вручную: Интернет-шлюз и исходящая PTT-передача отключены; приём и SOS остаются доступны."
                effectivePowerProfile == PowerProfile.TURBO -> "Турбо: BLE Coded PHY и частое сканирование запрашиваются, если оборудование это поддерживает."
                else -> "Баланс: сканирование адаптируется к экрану, передаче и состоянию батареи."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Text("ОФЛАЙН-ПЕРЕВОДЧИК ЭФИРА", style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Автоперевод входящих сообщений")
                Text("Определение языка и перевод на русский выполняются на устройстве.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = state.autoTranslateIncoming,
                onCheckedChange = viewModel::setAutoTranslateIncoming
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Переводить исходящие сообщения на язык собеседника")
                Text("Для ответа используется язык последнего входящего сообщения в выбранном чате.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = state.translateOutgoingToPeerLanguage,
                onCheckedChange = viewModel::setTranslateOutgoingToPeerLanguage
            )
        }
        Text("ЯЗЫКОВЫЕ ПАКЕТЫ • ЗАГРУЗКА ПО WI-FI", style = MaterialTheme.typography.labelLarge)
        Text(
            "После загрузки перевод работает без интернета. ML Kit не предоставляет процент загрузки модели; отображается фактический статус.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        listOf("en" to "Английский", "tr" to "Турецкий", "ar" to "Арабский", "zh" to "Китайский", "de" to "Немецкий", "fr" to "Французский", "es" to "Испанский", "ru" to "Русский").forEach { (tag, label) ->
            val model = state.languageModels[tag]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(label, modifier = Modifier.weight(1f))
                Text(
                    when (model?.status) {
                        com.volnamesh.app.data.translation.LanguageModelStatus.READY -> "ГОТОВО"
                        com.volnamesh.app.data.translation.LanguageModelStatus.DOWNLOADING -> "ЗАГРУЗКА…"
                        com.volnamesh.app.data.translation.LanguageModelStatus.FAILED -> "ОШИБКА"
                        else -> "НЕ СКАЧАНО"
                    },
                    style = MaterialTheme.typography.labelSmall
                )
                OutlinedButton(
                    onClick = { viewModel.downloadLanguageModel(tag) },
                    enabled = model?.status != com.volnamesh.app.data.translation.LanguageModelStatus.DOWNLOADING &&
                        model?.status != com.volnamesh.app.data.translation.LanguageModelStatus.READY
                ) { Text("Загрузить") }
            }
            if (model?.status == com.volnamesh.app.data.translation.LanguageModelStatus.DOWNLOADING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        Text("АВАРИЙНЫЙ МАЯК БАТАРЕИ", style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Контроль разряда (Маяк 5%)")
                Text(
                    "Однократно отправляет SOS при заряде 5% или ниже без зарядки. Повторное срабатывание — после зарядки до 10%. Требуются активный Mesh и доступная последняя геопозиция.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(
                checked = state.batteryBeaconEnabled,
                onCheckedChange = { enabled ->
                    if (!enabled) {
                        viewModel.setBatteryBeaconEnabled(false)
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
                            viewModel.setBatteryBeaconEnabled(true)
                        } else {
                            batteryLocationPermissionLauncher.launch(arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            ))
                        }
                    }
                }
            )
        }

        Text("ЗАЩИТА ОТ ОСТАНОВКИ В ФОНЕ", style = MaterialTheme.typography.titleMedium)
        if (state.batteryOptimizationIgnored) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF123A2B)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    "✓ Работа в фоне разрешена (оптимизация отключена)",
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    color = Color(0xFF00E676),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            Button(onClick = onOpenBatterySettings, modifier = Modifier.fillMaxWidth()) {
                Text("Запросить исключение из оптимизации батареи")
            }
        }
        OutlinedButton(onClick = onOpenAutostartSettings, modifier = Modifier.fillMaxWidth()) {
            Text("Открыть настройки автозапуска")
        }
        Text(batteryOptimizationGuidance, style = MaterialTheme.typography.bodySmall)
        Text(
            "Это рекомендации, а не обход ограничений Android. Даже исключение из Doze не гарантирует работу после принудительной остановки или ограничений прошивки.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.hotspotRequired) {
        AlertDialog(
            onDismissRequest = viewModel::dismissHotspotDialog,
            title = { Text("Нужна точка доступа Wi-Fi") },
            text = {
                Text("На этом телефоне не найден активный адрес Wi-Fi или точки доступа. Включите раздачу Wi-Fi, подключите к ней второй телефон и покажите ему QR-код.")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.dismissHotspotDialog()
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                    }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                }) { Text("Открыть настройки точки доступа") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissHotspotDialog) { Text("Позже") }
            }
        )
    }
    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            "Локальный сервер доступен только устройствам в одной Wi-Fi сети. Установка APK может потребовать разрешения Android на установку неизвестных приложений.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun shareInstalledApk(context: Context) {
    runCatching {
        val uri = ApkSharer.prepareInstallableApk(context)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "VolnaMesh APK", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Передать ВолнаMesh"))
    }.onFailure {
        android.widget.Toast.makeText(context, it.message ?: "Не удалось подготовить APK", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun QrCode(value: String, modifier: Modifier = Modifier) {
    val matrix = remember(value) {
        QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 256, 256)
    }
    Canvas(modifier = modifier) {
        val cellWidth = size.width / matrix.width
        val cellHeight = size.height / matrix.height
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                if (matrix[x, y]) {
                    drawRect(
                        color = Color.Black,
                        topLeft = androidx.compose.ui.geometry.Offset(x * cellWidth, y * cellHeight),
                        size = androidx.compose.ui.geometry.Size(cellWidth, cellHeight)
                    )
                }
            }
        }
    }
}


@Composable
private fun PowerProfileChoice(
    label: String,
    profile: PowerProfile,
    selected: PowerProfile,
    modifier: Modifier = Modifier,
    onSelect: (PowerProfile) -> Unit
) {
    OutlinedButton(
        onClick = { onSelect(profile) },
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected == profile) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface,
            contentColor = if (selected == profile) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface
        )
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
