package com.volnamesh.app.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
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
        Text("ЧАТЫ", style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
        ScrollableTabRow(selectedTabIndex = if (state.tab == ChatTab.CHANNEL) 0 else 1) {
            Tab(selected = state.tab == ChatTab.CHANNEL, onClick = { viewModel.selectTab(ChatTab.CHANNEL) }) {
                Text("ЭФИР КАНАЛА", modifier = Modifier.padding(14.dp))
            }
            Tab(selected = state.tab == ChatTab.PRIVATE, onClick = { viewModel.selectTab(ChatTab.PRIVATE) }) {
                Text("ЛИЧНЫЕ", modifier = Modifier.padding(14.dp))
            }
        }
        if (state.tab == ChatTab.CHANNEL) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..5).forEach { channel ->
                    TextButton(onClick = { viewModel.selectChannel(channel) }) {
                        Text(if (state.channelId == channel) "[$channel]" else channel.toString().padStart(2, '0'))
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
                Column(
                    modifier = Modifier.fillMaxWidth(0.88f)
                        .background(
                            if (message.outgoing) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(14.dp)
                        ).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(if (message.outgoing) "ВЫ" else message.senderId, style = MaterialTheme.typography.labelSmall)
                    Text(message.text)
                    Text(
                        "${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(message.timestampEpochMillis))} • ${message.routeLabel}",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            items(state.voiceNotes, key = { "voice-note:" + it.sessionKey }) { note ->
                Column(
                    modifier = Modifier.fillMaxWidth(0.88f)
                        .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("ГОЛОСОВОЕ СООБЩЕНИЕ • ${note.senderId}", style = MaterialTheme.typography.labelSmall)
                    Text("Длительность: ${note.durationMillis / 1_000} сек. • Кадров: ${note.frameCount}",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("Запись восстановлена из зашифрованного архива", style = MaterialTheme.typography.labelSmall)
                    Button(
                        onClick = { viewModel.playVoiceNote(note) },
                        enabled = state.playingVoiceNoteSessionKey == null
                    ) {
                        Text(
                            if (state.playingVoiceNoteSessionKey == note.sessionKey) "ВОСПРОИЗВЕДЕНИЕ…"
                            else "▶ СЛУШАТЬ"
                        )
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (state.recordingPtt) viewModel.stopPushToTalk()
                    else viewModel.startPushToTalk()
                },
                enabled = !state.recordingVoiceNote && !state.negotiatingPtt,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    when {
                        state.negotiatingPtt -> "HD…"
                        state.recordingPtt -> "■ PTT"
                        else -> "🎙 PTT"
                    },
                    maxLines = 1
                )
            }
            Box(
                modifier = Modifier
                    .weight(1.35f)
                    .height(52.dp)
                    .pointerInput(viewModel, state.recordingPtt, state.negotiatingPtt) {
                        detectTapGestures(onPress = {
                            var started = false
                            try {
                                if (!state.recordingPtt && !state.negotiatingPtt) {
                                    started = viewModel.startVoiceNote()
                                    if (started) tryAwaitRelease()
                                }
                            } finally {
                                if (started) {
                                    withContext(NonCancellable) { viewModel.stopVoiceNote() }
                                }
                            }
                        })
                    }
            ) {
                OutlinedButton(
                    onClick = {},
                    enabled = !state.recordingPtt && !state.negotiatingPtt,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Text(if (state.recordingVoiceNote) "■ ОТПУСТИ" else "🎙 УДЕРЖИВАЙ", maxLines = 1)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = viewModel::updateDraft,
                modifier = Modifier.weight(1f),
                label = { Text("Сообщение") },
                maxLines = 2
            )
            Button(
                onClick = viewModel::sendDraft,
                enabled = !state.sending && state.draft.isNotBlank()
            ) {
                Text("➤")
            }
        }
        if (state.recordingVoiceNote) {
            Text(
                "ЗАПИСЬ • ${voiceElapsedSeconds / 60}:${(voiceElapsedSeconds % 60).toString().padStart(2, '0')} • ОТПУСТИ ДЛЯ ОТПРАВКИ",
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
