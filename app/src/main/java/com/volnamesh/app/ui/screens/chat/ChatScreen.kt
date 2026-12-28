package com.volnamesh.app.ui.screens.chat

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.volnamesh.app.ui.components.TacticalPanel

@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var photoMenuExpanded by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var expandedPhoto by remember { mutableStateOf<ChatMessageUi?>(null) }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(viewModel::sendPhoto) }
    val cameraCapture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { saved ->
        val uri = cameraUri
        cameraUri = null
        if (saved && uri != null) {
            viewModel.sendPhoto(uri)
        } else if (!saved) {
            viewModel.reportUiError("Съёмка отменена. Фото не отправлено.")
        }
    }
    val galleryPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) expandedPhoto?.let(viewModel::saveImageToGallery)
        else viewModel.reportUiError("Разрешение на запись в галерею не предоставлено.")
    }
    val voiceElapsedSeconds by produceState(0, state.recordingVoiceNote) {
        value = 0
        while (state.recordingVoiceNote) {
            delay(1_000L)
            value += 1
        }
    }
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TacticalPanel {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("СООБЩЕНИЯ", style = MaterialTheme.typography.titleLarge, color = com.volnamesh.app.ui.theme.VolnaColors.TextPrimary)
                    Text(
                        "Каналы, личные диалоги и медиа",
                        style = MaterialTheme.typography.bodySmall,
                        color = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = com.volnamesh.app.ui.theme.VolnaColors.RadarEmerald.copy(alpha = 0.12f),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        com.volnamesh.app.ui.theme.VolnaColors.RadarEmerald.copy(alpha = 0.28f)
                    )
                ) {
                    Text(
                        "MESH • ${state.messages.size}",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        color = com.volnamesh.app.ui.theme.VolnaColors.RadarEmerald,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = com.volnamesh.app.ui.theme.VolnaColors.SurfaceCard,
            border = androidx.compose.foundation.BorderStroke(1.dp, com.volnamesh.app.ui.theme.VolnaColors.BorderSubtle)
        ) {
            ScrollableTabRow(
                selectedTabIndex = if (state.tab == ChatTab.CHANNEL) 0 else 1,
                containerColor = Color.Transparent,
                contentColor = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                edgePadding = 8.dp
            ) {
                Tab(selected = state.tab == ChatTab.CHANNEL, onClick = { viewModel.selectTab(ChatTab.CHANNEL) }) {
                    Text("ЭФИР КАНАЛА", modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp))
                }
                Tab(selected = state.tab == ChatTab.PRIVATE, onClick = { viewModel.selectTab(ChatTab.PRIVATE) }) {
                    Text("ЛИЧНЫЕ", modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp))
                }
            }
        }
        if (state.tab == ChatTab.CHANNEL) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                (1..5).forEach { channel ->
                    val selected = state.channelId == channel
                    Surface(
                        onClick = { viewModel.selectChannel(channel) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) com.volnamesh.app.ui.theme.VolnaColors.Brass.copy(alpha = 0.16f)
                            else com.volnamesh.app.ui.theme.VolnaColors.SurfaceRaised,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (selected) com.volnamesh.app.ui.theme.VolnaColors.Brass
                            else com.volnamesh.app.ui.theme.VolnaColors.BorderSubtle
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                channel.toString().padStart(2, '0'),
                                color = if (selected) com.volnamesh.app.ui.theme.VolnaColors.Brass
                                    else com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                if (selected) "В ЭФИРЕ" else "КАНАЛ",
                                color = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        } else {
            Text("Твой узел: ${state.localNodeId}", style = MaterialTheme.typography.labelSmall)
            Text("Введи ID узла собеседника, чтобы открыть личный чат. ID можно получить у собеседника.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.peerIdDraft,
                    onValueChange = viewModel::updatePeerIdDraft,
                    modifier = Modifier.weight(1f),
                    label = { Text("ID узла • 16 hex") },
                    singleLine = true
                )
                Button(
                    onClick = { viewModel.openPrivateConversation(state.peerIdDraft) },
                    enabled = state.peerIdDraft.isNotBlank()
                ) { Text("ОТКРЫТЬ") }
            }
            state.conversations.forEach { id ->
                val peer = id.split(":").firstOrNull { it != state.localNodeId }
                if (peer != null) {
                    TextButton(onClick = { viewModel.openPrivateConversation(peer) }) {
                        Text("Диалог • $peer", fontFamily = FontFamily.Monospace)
                    }
                }
            }
            state.selectedPeerId?.let { Text("Собеседник: $it", fontFamily = FontFamily.Monospace) }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.messages, key = { it.packetId }) { message ->
                val isBatteryBeacon = message.text.startsWith("⚠️ АВТО-МАЯК РАЗРЯДА:")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(0.88f),
                        shape = RoundedCornerShape(
                            topStart = 18.dp,
                            topEnd = 18.dp,
                            bottomEnd = if (message.outgoing) 5.dp else 18.dp,
                            bottomStart = if (message.outgoing) 18.dp else 5.dp
                        ),
                        color = when {
                            isBatteryBeacon -> Color(0xFF54232A)
                            message.outgoing -> com.volnamesh.app.ui.theme.VolnaColors.SurfaceRaised
                            else -> com.volnamesh.app.ui.theme.VolnaColors.SurfaceCard
                        },
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            when {
                                isBatteryBeacon -> com.volnamesh.app.ui.theme.VolnaColors.AlertCrimson.copy(alpha = 0.55f)
                                message.outgoing -> com.volnamesh.app.ui.theme.VolnaColors.CyberCyan.copy(alpha = 0.32f)
                                else -> com.volnamesh.app.ui.theme.VolnaColors.BorderSubtle
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    if (message.outgoing) "ВЫ" else message.senderId,
                                    color = if (message.outgoing) com.volnamesh.app.ui.theme.VolnaColors.CyberCyan
                                        else com.volnamesh.app.ui.theme.VolnaColors.Brass,
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Text(
                                    if (message.outgoing) "ОТПРАВЛЕНО" else "MESH",
                                    color = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                    if (message.imageBytes != null) {
                        val imageBitmap = remember(message.packetId) {
                            BitmapFactory.decodeByteArray(message.imageBytes, 0, message.imageBytes.size)?.asImageBitmap()
                        }
                        imageBitmap?.let { bitmap ->
                            Image(
                                bitmap = bitmap,
                                contentDescription = "Фото из Mesh-чата",
                                modifier = Modifier.fillMaxWidth().height(220.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { expandedPhoto = message },
                                contentScale = ContentScale.Crop
                            )
                        } ?: Text("Не удалось декодировать фото")
                        Text("WEBP • ${message.imageBytes.size / 1024} КБ", style = MaterialTheme.typography.labelSmall)
                    } else {
                        Text(
                            message.text,
                            color = if (isBatteryBeacon) Color.White else MaterialTheme.colorScheme.onSurface
                        )
                        state.translatedMessages[message.packetId]?.let { translated ->
                            Text(
                                translated,
                                color = MaterialTheme.colorScheme.tertiary,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (!message.outgoing && message.text.isNotBlank() &&
                            state.translatedMessages[message.packetId] == null &&
                            message.packetId !in state.translationNotNeededMessageIds
                        ) {
                            TextButton(
                                onClick = { viewModel.translateMessage(message) },
                                enabled = message.packetId !in state.translatingMessageIds
                            ) {
                                Text(
                                    if (message.packetId in state.translatingMessageIds) "ПЕРЕВОД…" else "ПЕРЕВЕСТИ ОФЛАЙН"
                                )
                            }
                        }
                    }
                    Text(
                        "${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(message.timestampEpochMillis))} • ${message.routeLabel}",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                    }
                }
            }
            items(state.voiceNotes, key = { "voice-note:" + it.sessionKey }) { note ->
                Surface(
                    modifier = Modifier.fillMaxWidth(0.88f),
                    shape = RoundedCornerShape(16.dp),
                    color = com.volnamesh.app.ui.theme.VolnaColors.SurfaceCard,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        com.volnamesh.app.ui.theme.VolnaColors.Brass.copy(alpha = 0.32f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(13.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Text(
                                "ГОЛОСОВОЕ СООБЩЕНИЕ",
                                color = com.volnamesh.app.ui.theme.VolnaColors.Brass,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                "АРХИВ • MESH",
                                color = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        Text(
                            note.senderId,
                            color = com.volnamesh.app.ui.theme.VolnaColors.TextPrimary,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            "Длительность: ${note.durationMillis / 1_000} сек. • Кадров: ${note.frameCount}",
                            color = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Запись восстановлена из зашифрованного архива",
                            color = com.volnamesh.app.ui.theme.VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Button(
                            onClick = { viewModel.toggleVoiceNotePlayback(note) },
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = com.volnamesh.app.ui.theme.VolnaColors.Brass.copy(alpha = 0.18f),
                                contentColor = com.volnamesh.app.ui.theme.VolnaColors.Brass
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (state.playingVoiceNoteSessionKey == note.sessionKey) {
                                if (state.voiceNotePlaybackPaused) "▶ ПРОДОЛЖИТЬ" else "Ⅱ ПАУЗА"
                            } else "▶ СЛУШАТЬ")
                        }
                    }
                }
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.incomingPacketErrors > 0) {
            Text(
                "ОШИБКИ ПРИЁМА ПАКЕТОВ: ${state.incomingPacketErrors}",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall
            )
        }
        if (state.droppedAudioFrames > 0) {
            Text(
                "ПРЕДУПРЕЖДЕНИЕ: потеряно аудиокадров — ${state.droppedAudioFrames}",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall
            )
        }
        val pulseAlpha by rememberInfiniteTransition(label = "voice-recording-pulse")
            .animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(650, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "voice-recording-alpha"
            )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = com.volnamesh.app.ui.theme.VolnaColors.SurfaceCard,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                com.volnamesh.app.ui.theme.VolnaColors.BorderSubtle
            )
        ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Button(
                onClick = viewModel::onVoiceNoteButtonClick,
                enabled = !state.startingVoiceNote && !state.recordingPtt,
                modifier = Modifier.size(56.dp)
            ) {
                Text(
                    when {
                        state.startingVoiceNote -> "…"
                        state.recordingVoiceNote -> "■"
                        else -> "🎙"
                    }
                )
            }
            Box {
                OutlinedButton(
                    onClick = { photoMenuExpanded = true },
                    enabled = !state.sending,
                    modifier = Modifier.height(56.dp)
                ) { Text("📎") }
                DropdownMenu(
                    expanded = photoMenuExpanded,
                    onDismissRequest = { photoMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Выбрать фото") },
                        onClick = {
                            photoMenuExpanded = false
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Сделать снимок") },
                        onClick = {
                            photoMenuExpanded = false
                            runCatching {
                                // file_paths.xml exposes only cacheDir/camera/, not the cache root.
                                // Keeping the capture file inside this directory is required by FileProvider.
                                val cameraDirectory = File(context.cacheDir, "camera")
                                if (!cameraDirectory.exists() && !cameraDirectory.mkdirs()) {
                                    error("Не удалось создать каталог временных снимков.")
                                }
                                // Remove abandoned captures left by a canceled camera activity.
                                cameraDirectory.listFiles()
                                    ?.filter { it.isFile && it.name.startsWith("volnamesh-camera-") }
                                    ?.forEach { stale ->
                                        if (System.currentTimeMillis() - stale.lastModified() > 24L * 60L * 60L * 1_000L) {
                                            stale.delete()
                                        }
                                    }
                                val file = File.createTempFile("volnamesh-camera-", ".jpg", cameraDirectory)
                                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            }.onSuccess { uri ->
                                cameraUri = uri
                                cameraCapture.launch(uri)
                            }.onFailure { error ->
                                cameraUri = null
                                viewModel.reportUiError(
                                    error.message ?: "Не удалось подготовить снимок с камеры."
                                )
                            }
                        }
                    )
                }
            }
            OutlinedTextField(
                value = state.draft,
                onValueChange = viewModel::updateDraft,
                modifier = Modifier.weight(1f),
                label = { Text("Сообщение") },
                singleLine = true
            )
            Button(
                onClick = viewModel::sendDraft,
                enabled = !state.sending && state.draft.isNotBlank()
            ) {
                Text("➤")
            }
        }
        }
        if (state.recordingVoiceNote) {
            Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    Modifier.size(9.dp).graphicsLayer { alpha = pulseAlpha }
                        .background(Color(0xFFFF3B4E), CircleShape)
                )
                Text(
                    "ЗАПИСЬ • ${voiceElapsedSeconds / 60}:${(voiceElapsedSeconds % 60).toString().padStart(2, '0')} • НАЖМИ ЕЩЁ РАЗ ДЛЯ ОТПРАВКИ",
                    color = Color(0xFFFF5252),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    } 
    expandedPhoto?.let { message ->
        val bitmap = remember(message.packetId) {
            message.imageBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
        }
        Dialog(
            onDismissRequest = { expandedPhoto = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                bitmap?.let {
                    Image(
                        bitmap = it,
                        contentDescription = "Фото на весь экран",
                        modifier = Modifier.fillMaxWidth().height(420.dp),
                        contentScale = ContentScale.Fit
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT < 29 &&
                            androidx.core.content.ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            galleryPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            viewModel.saveImageToGallery(message)
                        }
                    }) {
                        Text("СОХРАНИТЬ")
                    }
                    OutlinedButton(onClick = { expandedPhoto = null }) {
                        Text("ЗАКРЫТЬ")
                    }
                }
            }
        }
    }

}
