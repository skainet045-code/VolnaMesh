package com.volnamesh.app.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.data.chat.ChatMessageDao
import com.volnamesh.app.data.audio.PttAudioRecorder
import com.volnamesh.app.data.chat.ChatMessageEntity
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.NetworkMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import javax.inject.Inject

enum class ChatTab { CHANNEL, PRIVATE }

data class ChatMessageUi(
    val packetId: String,
    val senderId: String,
    val text: String,
    val timestampEpochMillis: Long,
    val outgoing: Boolean,
    val routeLabel: String
)

data class ChatUiState(
    val tab: ChatTab = ChatTab.CHANNEL,
    val channelId: Int = 1,
    val selectedPeerId: String? = null,
    val messages: List<ChatMessageUi> = emptyList(),
    val conversations: List<String> = emptyList(),
    val draft: String = "",
    val localNodeId: String = "",
    val error: String? = null,
    val sending: Boolean = false,
    val recordingVoiceNote: Boolean = false
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val dao: ChatMessageDao,
    private val identity: NodeIdentityStore,
    private val channelKeys: ChannelKeyProvider,
    private val encryption: MeshPacketEncryption,
    private val transport: HybridTransportManager,
    private val recorder: PttAudioRecorder
) : ViewModel() {
    private val localNodeId = identity.getOrCreateNodeId()
    private val mutableState = MutableStateFlow(ChatUiState(localNodeId = localNodeId))
    val uiState: StateFlow<ChatUiState> = mutableState.asStateFlow()
    private var messageObservationJob: Job? = null

    init {
        viewModelScope.launch {
            transport.incomingPackets.collect { packet ->
                if (packet.payloadType == MeshPayloadType.TEXT &&
                    packet.recipientId in listOf(MeshPacket.BROADCAST_RECIPIENT, localNodeId) &&
                    packet.senderId != localNodeId
                ) persistIncoming(packet)
            }
        }
        viewModelScope.launch {
            dao.observeConversationIds().collect { ids ->
                mutableState.value = mutableState.value.copy(conversations = ids)
            }
        }
        observeSelectedMessages()
    }

    fun selectTab(tab: ChatTab) {
        mutableState.value = mutableState.value.copy(tab = tab, messages = emptyList())
        observeSelectedMessages()
    }

    fun selectChannel(channelId: Int) {
        require(channelId in 1..99)
        mutableState.value = mutableState.value.copy(
            channelId = channelId, tab = ChatTab.CHANNEL, selectedPeerId = null, messages = emptyList()
        )
        observeSelectedMessages()
    }

    fun openPrivateConversation(peerId: String) {
        if (peerId == localNodeId || peerId.isBlank()) return
        mutableState.value = mutableState.value.copy(
            tab = ChatTab.PRIVATE, selectedPeerId = peerId, messages = emptyList()
        )
        observeSelectedMessages()
    }

    fun updateDraft(value: String) {
        mutableState.value = mutableState.value.copy(draft = value.take(MAX_MESSAGE_CHARS))
    }

    fun startVoiceNote() {
        val channelId = mutableState.value.channelId
        viewModelScope.launch {
            runCatching { recorder.startVoiceNote(channelId) }
                .onSuccess { started ->
                    if (started) mutableState.value = mutableState.value.copy(recordingVoiceNote = true, error = null)
                }
                .onFailure { error ->
                    mutableState.value = mutableState.value.copy(error = error.message ?: "Не удалось начать запись")
                }
        }
    }

    fun stopVoiceNote() {
        viewModelScope.launch {
            runCatching { recorder.stop() }
                .onSuccess {
                    mutableState.value = mutableState.value.copy(recordingVoiceNote = false)
                }
                .onFailure { error ->
                    mutableState.value = mutableState.value.copy(
                        recordingVoiceNote = false,
                        error = error.message ?: "Не удалось завершить голосовое сообщение"
                    )
                }
        }
    }

    fun sendDraft() {
        val state = mutableState.value
        val message = state.draft.trim()
        if (message.isEmpty() || state.sending) return
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(sending = true, error = null)
            try {
                val recipient = if (state.tab == ChatTab.PRIVATE) {
                    state.selectedPeerId ?: error("Выбери собеседника")
                } else MeshPacket.BROADCAST_RECIPIENT
                val key = channelKeys.keyFor(state.channelId) ?: error("Канал закрыт: сначала введи пароль")
                val packet = encryption.seal(
                    plaintext = message.toByteArray(StandardCharsets.UTF_8),
                    key = key,
                    senderId = localNodeId,
                    recipientId = recipient,
                    channelId = state.channelId,
                    payloadType = MeshPayloadType.TEXT
                )
                val accepted = withContext(Dispatchers.IO) { transport.send(packet) }
                if (!accepted) error("Пакет не отправлен: нет активного транспорта")
                dao.insert(packet.toEntity())
                mutableState.value = mutableState.value.copy(draft = "")
            } catch (exception: Exception) {
                mutableState.value = mutableState.value.copy(
                    error = exception.message ?: "Не удалось отправить сообщение"
                )
            } finally {
                mutableState.value = mutableState.value.copy(sending = false)
            }
        }
    }

    private fun observeSelectedMessages() {
        val state = mutableState.value
        messageObservationJob?.cancel()
        messageObservationJob = viewModelScope.launch {
            val source = if (state.tab == ChatTab.CHANNEL) {
                dao.observeChannel(state.channelId)
            } else {
                val peer = state.selectedPeerId ?: return@launch
                dao.observeConversation(conversationId(localNodeId, peer))
            }
            source.collect { rows ->
                val latest = mutableState.value
                if (latest.tab == state.tab && latest.channelId == state.channelId &&
                    latest.selectedPeerId == state.selectedPeerId
                ) mutableState.value = latest.copy(messages = rows.mapNotNull(::toUi))
            }
        }
    }

    private suspend fun persistIncoming(packet: MeshPacket) {
        runCatching {
            val key = channelKeys.keyFor(packet.channelId) ?: return
            val clear = encryption.open(packet, key)
            val text = String(clear, StandardCharsets.UTF_8)
            if (text.isBlank() || text.length > MAX_MESSAGE_CHARS) return
            dao.insert(packet.toEntity(text))
        }
    }

    private fun MeshPacket.toEntity(clearText: String? = null): ChatMessageEntity {
        val conversation = if (recipientId == MeshPacket.BROADCAST_RECIPIENT) "" else conversationId(senderId, recipientId)
        return ChatMessageEntity(
            packetId = packetId.toString(),
            channelId = channelId,
            senderId = senderId,
            recipientId = recipientId,
            conversationId = conversation,
            payloadType = payloadType.wireValue,
            timestampEpochMillis = timestampEpochMillis,
            encodedPacket = MeshPacketCodec.encode(this),
            routeLabel = "маршрут не подтверждён"
        )
    }

    private fun toUi(row: ChatMessageEntity): ChatMessageUi? = runCatching {
        val packet = MeshPacketCodec.decode(row.encodedPacket)
        val key = channelKeys.keyFor(packet.channelId) ?: return null
        val clear = encryption.open(packet, key)
        ChatMessageUi(
            packetId = row.packetId,
            senderId = row.senderId,
            text = String(clear, StandardCharsets.UTF_8),
            timestampEpochMillis = row.timestampEpochMillis,
            outgoing = row.senderId == localNodeId,
            routeLabel = row.routeLabel
        )
    }.getOrNull()

    private fun conversationId(first: String, second: String): String =
        listOf(first, second).sorted().joinToString(":")

    companion object { private const val MAX_MESSAGE_CHARS = 4_000 }
}
