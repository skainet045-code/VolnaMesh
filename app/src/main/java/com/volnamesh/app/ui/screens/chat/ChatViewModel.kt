package com.volnamesh.app.ui.screens.chat

import android.Manifest
import android.content.Context
import android.net.Uri
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Environment
import java.io.File
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.audio.PttChannelStore
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.data.chat.ChatMessageDao
import com.volnamesh.app.data.image.ImageCompressor
import com.volnamesh.app.data.settings.AppSettingsStore
import com.volnamesh.app.data.translation.OfflineTranslatorManager
import com.volnamesh.app.data.audio.PttAudioRecorder
import com.volnamesh.app.service.MeshForegroundService
import com.volnamesh.app.data.audio.PttAudioPlayer
import com.volnamesh.app.data.chat.ChatMessageEntity
import com.volnamesh.app.domain.audio.VoiceFrameCodec
import com.volnamesh.app.domain.audio.VoiceControlMessage
import com.volnamesh.app.domain.audio.VoiceControlMessageCodec
import com.volnamesh.app.domain.audio.VoiceControlType
import com.volnamesh.app.domain.audio.VoiceNegotiationSessionStore
import com.volnamesh.app.domain.audio.VoiceQualitySnapshot
import com.volnamesh.app.domain.audio.VoiceNoteArchiveAbortPolicy
import com.volnamesh.app.domain.audio.VoiceNoteArchiveRestorer
import com.volnamesh.app.domain.audio.VoiceNoteSignal
import com.volnamesh.app.domain.audio.VoiceNoteSignalCodec
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.core.power.PowerProfile
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.MeshTransportId
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import javax.inject.Inject

enum class ChatTab { CHANNEL, PRIVATE }

data class ChatMessageUi(
    val packetId: String,
    val senderId: String,
    val text: String,
    val timestampEpochMillis: Long,
    val outgoing: Boolean,
    val routeLabel: String,
    val imageBytes: ByteArray? = null,
    val translatedText: String? = null
)

data class VoiceNoteUi(
    val sessionKey: String,
    val senderId: String,
    val timestampEpochMillis: Long,
    val durationMillis: Long,
    val frameCount: Int
)

data class ChatUiState(
    val tab: ChatTab = ChatTab.CHANNEL,
    val channelId: Int = 1,
    val selectedPeerId: String? = null,
    val peerIdDraft: String = "",
    val messages: List<ChatMessageUi> = emptyList(),
    val voiceNotes: List<VoiceNoteUi> = emptyList(),
    val conversations: List<String> = emptyList(),
    val draft: String = "",
    val localNodeId: String = "",
    val error: String? = null,
    val sending: Boolean = false,
    val recordingVoiceNote: Boolean = false,
    val startingVoiceNote: Boolean = false,
    val recordingPtt: Boolean = false,
    val negotiatingPtt: Boolean = false,
    val droppedAudioFrames: Long = 0L,
    val incomingPacketErrors: Long = 0L,
    val playingVoiceNoteSessionKey: String? = null,
    val voiceNotePlaybackPaused: Boolean = false,
    val autoTranslateIncoming: Boolean = false,
    val translateOutgoingToPeerLanguage: Boolean = false,
    val translatedMessages: Map<String, String> = emptyMap(),
    val translatingMessageIds: Set<String> = emptySet(),
    val translationNotNeededMessageIds: Set<String> = emptySet()
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ChatMessageDao,
    identity: NodeIdentityStore,
    private val channelKeys: ChannelKeyProvider,
    private val encryption: MeshPacketEncryption,
    private val transport: HybridTransportManager,
    private val recorder: PttAudioRecorder,
    private val audioPlayer: PttAudioPlayer,
    private val voiceNegotiation: VoiceNegotiationSessionStore,
    private val imageCompressor: ImageCompressor,
    private val settings: AppSettingsStore,
    private val translator: OfflineTranslatorManager,
    private val pttChannelStore: PttChannelStore
) : ViewModel() {
    private val localNodeId = identity.getOrCreateNodeId()
    private val mutableState = MutableStateFlow(ChatUiState(localNodeId = localNodeId, channelId = pttChannelStore.channelId.value))
    val uiState: StateFlow<ChatUiState> = mutableState.asStateFlow()
    private var messageObservationJob: Job? = null
    private var voiceNoteObservationJob: Job? = null
    private var voiceNotePlaybackJob: Job? = null
    private val voiceNoteArchiveRestorer = VoiceNoteArchiveRestorer()
    private val voiceNoteArchiveAbortPolicy = VoiceNoteArchiveAbortPolicy(voiceNoteArchiveRestorer)
    private val sendMutex = Mutex()
    private val replyLanguageByChannel = mutableMapOf<Int, Pair<Long, String>>()
    private val replyLanguageByPeer = mutableMapOf<String, Pair<Long, String>>()
    private val inspectedReplyLanguageMessageIds = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            pttChannelStore.channelId.collect { channelId ->
                if (mutableState.value.channelId != channelId) {
                    mutableState.value = mutableState.value.copy(channelId = channelId)
                    if (mutableState.value.tab == ChatTab.CHANNEL) observeSelectedMessages()
                }
            }
        }
        // The foreground service writes encrypted wire packets to Room first.
        // Polling also retries packets whose channel key has not been entered yet.
        viewModelScope.launch {
            var lastInboxCleanupEpochMillis = 0L
            while (true) {
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastInboxCleanupEpochMillis >= INCOMING_CLEANUP_INTERVAL_MILLIS) {
                        dao.deleteOldIncomingPackets(now - INCOMING_RETENTION_MILLIS)
                        lastInboxCleanupEpochMillis = now
                    }
                    val rows = dao.getPendingIncomingPackets(INCOMING_BATCH_SIZE)
                    rows.forEach { row ->
                        try {
                            val packet = runCatching { MeshPacketCodec.decode(row.encodedPacket) }.getOrNull()
                            val ingress = runCatching { MeshTransportId.valueOf(row.ingress) }.getOrNull()
                            val processed = if (packet != null && ingress != null) {
                                processIncomingPacket(packet, ingress)
                            } else true
                            if (processed) dao.markIncomingPacketProcessed(row.packetId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (exception: Exception) {
                            val current = mutableState.value
                            mutableState.value = current.copy(
                                incomingPacketErrors = current.incomingPacketErrors + 1,
                                error = exception.message ?: "Не удалось обработать входящий Mesh-пакет; он останется в очереди"
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    val current = mutableState.value
                    mutableState.value = current.copy(
                        incomingPacketErrors = current.incomingPacketErrors + 1,
                        error = exception.message ?: "Не удалось прочитать очередь входящих Mesh-пакетов"
                    )
                }
                kotlinx.coroutines.delay(INCOMING_RETRY_INTERVAL_MILLIS)
            }
        }
        viewModelScope.launch {
            dao.observeConversationIds().collect { ids ->
                mutableState.value = mutableState.value.copy(conversations = ids)
            }
        }
        viewModelScope.launch {
            audioPlayer.qualityReports.collect { report ->
                sendVoiceQualityReport(report)
            }
        }
        viewModelScope.launch {
            recorder.captureError.collect { message ->
                if (message != null) mutableState.value = mutableState.value.copy(error = message)
            }
        }
        viewModelScope.launch {
            recorder.droppedFrameCount.collect { count ->
                mutableState.value = mutableState.value.copy(droppedAudioFrames = count)
            }
        }
        viewModelScope.launch {
            settings.autoTranslateIncoming.collect { enabled ->
                mutableState.value = mutableState.value.copy(autoTranslateIncoming = enabled)
                if (enabled) {
                    mutableState.value.messages.filter { !it.outgoing && it.text.isNotBlank() }
                        .forEach(::translateMessage)
                }
            }
        }
        viewModelScope.launch {
            settings.translateOutgoingToPeerLanguage.collect { enabled ->
                mutableState.value = mutableState.value.copy(translateOutgoingToPeerLanguage = enabled)
            }
        }
        observeSelectedMessages()
    }

    fun selectTab(tab: ChatTab) {
        mutableState.value = mutableState.value.copy(tab = tab, messages = emptyList(), voiceNotes = emptyList())
        observeSelectedMessages()
    }

    fun selectChannel(channelId: Int) {
        require(channelId in 1..99)
        if (channelId != 1 && channelKeys.keyFor(channelId) == null) {
            mutableState.value = mutableState.value.copy(error = "Сначала открой этот закрытый канал во вкладке «Рация».")
            return
        }
        pttChannelStore.setChannelId(channelId)
        mutableState.value = mutableState.value.copy(
            channelId = channelId, tab = ChatTab.CHANNEL, selectedPeerId = null, messages = emptyList(), voiceNotes = emptyList()
        )
        observeSelectedMessages()
    }

    fun updatePeerIdDraft(value: String) {
        val normalized = value.filterNot(Char::isWhitespace).take(NODE_ID_LENGTH)
        mutableState.value = mutableState.value.copy(peerIdDraft = normalized, error = null)
    }

    fun openPrivateConversation(peerId: String) {
        val normalizedPeerId = peerId.trim().lowercase()
        if (!normalizedPeerId.matches(NODE_ID_REGEX)) {
            mutableState.value = mutableState.value.copy(error = "ID узла должен содержать 16 шестнадцатеричных символов")
            return
        }
        if (normalizedPeerId == localNodeId.lowercase()) {
            mutableState.value = mutableState.value.copy(error = "Нельзя открыть личный чат с собственным узлом")
            return
        }
        mutableState.value = mutableState.value.copy(
            tab = ChatTab.PRIVATE,
            selectedPeerId = normalizedPeerId,
            peerIdDraft = normalizedPeerId,
            messages = emptyList(),
            voiceNotes = emptyList(),
            error = null
        )
        observeSelectedMessages()
    }

    fun reportUiError(message: String) {
        mutableState.value = mutableState.value.copy(error = message)
    }

    fun updateDraft(value: String) {
        mutableState.value = mutableState.value.copy(draft = value.take(ChatTextCodec.MAX_MESSAGE_CHARS))
    }

    fun onVoiceNoteButtonClick() {
        val current = mutableState.value
        if (current.recordingVoiceNote) {
            viewModelScope.launch { stopVoiceNote() }
            return
        }
        if (current.startingVoiceNote || current.recordingPtt) return

        mutableState.value = current.copy(startingVoiceNote = true, error = null)
        viewModelScope.launch {
            try {
                startVoiceNote()
            } finally {
                mutableState.value = mutableState.value.copy(startingVoiceNote = false)
            }
        }
    }

    suspend fun startVoiceNote(): Boolean {
        if (transport.effectivePowerProfile.value.effective == PowerProfile.SURVIVAL) {
            mutableState.value = mutableState.value.copy(
                error = "Режим «Выживание»: исходящая передача отключена. Приём сообщений и SOS доступны."
            )
            return false
        }
        return try {
            ensureMeshServiceReady(includeMicrophone = true)
            val started = recorder.startVoiceNote(mutableState.value.channelId)
            mutableState.value = mutableState.value.copy(
                recordingVoiceNote = started,
                error = if (started) null else "Запись уже активна или микрофон недоступен"
            )
            started
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(
                recordingVoiceNote = false,
                error = error.message ?: "Не удалось начать запись"
            )
            false
        }
    }

    suspend fun stopVoiceNote() {
        try {
            recorder.stop()
            mutableState.value = mutableState.value.copy(recordingVoiceNote = false, startingVoiceNote = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(
                recordingVoiceNote = false,
                error = error.message ?: "Не удалось завершить голосовое сообщение"
            )
        }
    }

    private suspend fun ensureMeshServiceReady(includeMicrophone: Boolean) {
        val serviceReady = MeshForegroundService.isRunning && transport.awaitStarted(100L)
        val microphoneReady = !includeMicrophone || MeshForegroundService.isMicrophoneForegroundEnabled
        if (!serviceReady || !microphoneReady) {
            // A running service may have been started without the microphone FGS type.
            // Send an explicit upgrade request instead of treating transport readiness as enough.
            ContextCompat.startForegroundService(
                context,
                MeshForegroundService.createStartIntent(context, includeMicrophone)
            )
        }
        check(transport.awaitStarted()) {
            "Не удалось запустить Mesh-транспорт. Проверьте разрешения и повторите попытку."
        }
        check(!includeMicrophone || MeshForegroundService.isMicrophoneForegroundEnabled) {
            "Android не разрешил фоновый доступ к микрофону. Проверьте разрешение на запись звука."
        }
    }

    fun toggleVoiceNotePlayback(note: VoiceNoteUi) {
        if (mutableState.value.playingVoiceNoteSessionKey == note.sessionKey) {
            val pause = !mutableState.value.voiceNotePlaybackPaused
            audioPlayer.setVoiceNotePaused(pause)
            mutableState.value = mutableState.value.copy(voiceNotePlaybackPaused = pause)
            return
        }
        voiceNotePlaybackJob?.cancel()
        voiceNotePlaybackJob = viewModelScope.launch {
            mutableState.value = mutableState.value.copy(
                playingVoiceNoteSessionKey = note.sessionKey,
                voiceNotePlaybackPaused = false,
                error = null
            )
            try {
                val rows = dao.getVoiceNotePackets(note.sessionKey)
                require(rows.isNotEmpty()) { "Архив голосовой заметки не найден" }
                val payloads = rows.mapNotNull { row ->
                    runCatching {
                        val packet = MeshPacketCodec.decode(row.encodedPacket)
                        require(packet.channelId == mutableState.value.channelId)
                        require(packet.senderId == note.senderId)
                        val key = channelKeys.keyFor(packet.channelId) ?: return@runCatching null
                        encryption.open(packet, key)
                    }.getOrNull()
                }
                val snapshot = voiceNoteArchiveRestorer.restore(
                    note.senderId,
                    mutableState.value.channelId,
                    payloads,
                    System.currentTimeMillis()
                ) ?: error("Голосовая заметка неполная или повреждена")
                val played = withContext(Dispatchers.IO) { audioPlayer.playVoiceNote(snapshot) }
                if (!played) {
                    mutableState.value = mutableState.value.copy(
                        error = "Воспроизведение остановлено: активна PTT-связь или аудиовыход недоступен"
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                mutableState.value = mutableState.value.copy(
                    error = exception.message ?: "Не удалось воспроизвести голосовую заметку"
                )
            } finally {
                if (mutableState.value.playingVoiceNoteSessionKey == note.sessionKey) {
                    mutableState.value = mutableState.value.copy(playingVoiceNoteSessionKey = null, voiceNotePlaybackPaused = false)
                }
            }
        }
    }

    fun playVoiceNote(note: VoiceNoteUi) = toggleVoiceNotePlayback(note)

    fun startPushToTalk() {
        if (mutableState.value.recordingPtt || mutableState.value.negotiatingPtt) return
        viewModelScope.launch {
            val state = mutableState.value
            if (transport.effectivePowerProfile.value.effective == PowerProfile.SURVIVAL) {
                mutableState.value = state.copy(
                    error = "Режим «Выживание»: исходящая передача отключена."
                )
                return@launch
            }
            val peerId = if (state.tab == ChatTab.PRIVATE) state.selectedPeerId else null
            val sessionId = if (peerId != null) {
                voiceNegotiation.beginPrivate(state.channelId, peerId)
            } else {
                voiceNegotiation.clear()
                null
            }
            mutableState.value = state.copy(negotiatingPtt = peerId != null, error = null)
            try {
                if (peerId != null && recorder.supportsHdCapture()) {
                    val now = System.currentTimeMillis()
                    val request = VoiceControlMessage(
                        type = VoiceControlType.CAPABILITY_REQUEST,
                        channelId = state.channelId,
                        sessionId = checkNotNull(sessionId),
                        issuedAtEpochMillis = now,
                        expiresAtEpochMillis = now + VoiceNegotiationSessionStore.NEGOTIATION_LIFETIME_MS,
                        supportsAdpcm = true,
                        supportsOpus48Khz = true
                    )
                    if (sendVoiceControl(request, peerId)) {
                        voiceNegotiation.awaitOpus(state.channelId)
                    }
                }
                val started = recorder.startPushToTalk(state.channelId)
                if (!started) error("Передача уже активна или микрофон недоступен")
                mutableState.value = mutableState.value.copy(
                    recordingPtt = true,
                    negotiatingPtt = false,
                    error = if (peerId != null && !voiceNegotiation.isOpusEnabled(state.channelId)) {
                        "Собеседник не подтвердил HD Voice — используется совместимый ADPCM"
                    } else null
                )
            } catch (cancelled: CancellationException) {
                voiceNegotiation.clear()
                throw cancelled
            } catch (exception: Exception) {
                voiceNegotiation.clear()
                mutableState.value = mutableState.value.copy(
                    recordingPtt = false,
                    negotiatingPtt = false,
                    error = exception.message ?: "Не удалось начать PTT"
                )
            }
        }
    }

    fun stopPushToTalk() {
        viewModelScope.launch {
            try {
                recorder.stop()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                mutableState.value = mutableState.value.copy(
                    error = exception.message ?: "Не удалось остановить PTT"
                )
            } finally {
                voiceNegotiation.clear()
                mutableState.value = mutableState.value.copy(
                    recordingPtt = false,
                    negotiatingPtt = false
                )
            }
        }
    }

    private suspend fun handleVoiceControl(packet: MeshPacket) {
        val key = channelKeys.keyFor(packet.channelId) ?: return
        val plaintext = runCatching { encryption.open(packet, key) }.getOrNull() ?: return
        val message = runCatching { VoiceControlMessageCodec.decode(plaintext) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        if (message.channelId != packet.channelId || !message.isValidAt(now)) return

        when (message.type) {
            VoiceControlType.CAPABILITY_REQUEST -> {
                if (packet.recipientId != localNodeId || !recorder.supportsHdCapture()) return
                val issuedAt = System.currentTimeMillis()
                val expiresAt = minOf(
                    message.expiresAtEpochMillis,
                    issuedAt + VoiceNegotiationSessionStore.NEGOTIATION_LIFETIME_MS
                )
                if (expiresAt <= issuedAt) return
                val ack = VoiceControlMessage(
                    type = VoiceControlType.CAPABILITY_ACK,
                    channelId = packet.channelId,
                    sessionId = message.sessionId,
                    issuedAtEpochMillis = issuedAt,
                    expiresAtEpochMillis = expiresAt,
                    supportsAdpcm = true,
                    supportsOpus48Khz = true
                )
                sendVoiceControl(ack, packet.senderId)
            }
            VoiceControlType.CAPABILITY_ACK -> {
                if (packet.recipientId != localNodeId) return
                voiceNegotiation.acknowledge(
                    senderId = packet.senderId,
                    channelId = message.channelId,
                    sessionId = message.sessionId,
                    expiresAtEpochMillis = message.expiresAtEpochMillis,
                    supportsAdpcm = message.supportsAdpcm,
                    supportsOpus48Khz = message.supportsOpus48Khz,
                    nowEpochMillis = now
                )
            }
            VoiceControlType.QUALITY_REPORT -> {
                if (packet.recipientId != localNodeId) return
                if (!voiceNegotiation.isCurrentPeerSession(
                        peerId = packet.senderId,
                        channelId = message.channelId,
                        sessionId = message.sessionId,
                        nowEpochMillis = now
                    )
                ) return
                recorder.applyRemoteVoiceQuality(
                    sessionId = message.sessionId,
                    lossPercent = message.lossPercent,
                    jitterMillis = message.jitterMillis,
                    plcFrames = message.plcFrames,
                    decodeErrors = message.decodeErrors
                )
            }
        }
    }

    private suspend fun sendVoiceQualityReport(report: VoiceQualitySnapshot) {
        val now = System.currentTimeMillis()
        val message = VoiceControlMessage(
            type = VoiceControlType.QUALITY_REPORT,
            channelId = report.channelId,
            sessionId = report.sessionId,
            issuedAtEpochMillis = now,
            expiresAtEpochMillis = now + 10_000L,
            supportsAdpcm = true,
            supportsOpus48Khz = true,
            lossPercent = report.lossPercent,
            jitterMillis = report.jitterMillis,
            fecRecoveries = report.fecRecoveries,
            plcFrames = report.plcFrames,
            decodeErrors = report.decodeErrors
        )
        sendVoiceControl(message, report.senderId)
    }

    private suspend fun sendVoiceControl(
        message: VoiceControlMessage,
        recipientId: String
    ): Boolean {
        val key = channelKeys.keyFor(message.channelId) ?: return false
        val packet = encryption.seal(
            plaintext = VoiceControlMessageCodec.encode(message),
            key = key,
            senderId = localNodeId,
            recipientId = recipientId,
            channelId = message.channelId,
            payloadType = MeshPayloadType.CONTROL
        )
        return withContext(Dispatchers.IO) { transport.send(packet) }
    }

    fun sendPhoto(uri: Uri) {
        viewModelScope.launch {
            if (transport.effectivePowerProfile.value.effective == PowerProfile.SURVIVAL) {
                mutableState.value = mutableState.value.copy(error = "Режим «Выживание»: исходящая передача отключена.")
                return@launch
            }
            mutableState.value = mutableState.value.copy(sending = true, error = null)
            try {
                val state = mutableState.value
                val recipient = if (state.tab == ChatTab.PRIVATE) {
                    state.selectedPeerId ?: error("Сначала укажи ID собеседника")
                } else MeshPacket.BROADCAST_RECIPIENT
                val key = channelKeys.keyFor(state.channelId) ?: error("Канал закрыт: сначала введи пароль")
                val compressed = imageCompressor.compress(uri)
                val packet = encryption.seal(
                    plaintext = compressed.bytes,
                    key = key,
                    senderId = localNodeId,
                    recipientId = recipient,
                    channelId = state.channelId,
                    payloadType = MeshPayloadType.IMAGE_WEBP
                )
                // Persist the encrypted packet before network I/O so process death or
                // a transport outage cannot erase the user's photo.
                dao.insert(packet.toEntity("outgoing-pending"))
                ensureMeshServiceReady(includeMicrophone = false)
                val accepted = withContext(Dispatchers.IO) { transport.send(packet) }
                if (accepted) {
                    dao.markOutgoingPacketAccepted(packet.packetId.toString())
                } else {
                    mutableState.value = mutableState.value.copy(
                        error = "Фото сохранено в исходящих и будет отправлено при появлении связи."
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                mutableState.value = mutableState.value.copy(error = exception.message ?: "Не удалось отправить фото")
            } finally {
                mutableState.value = mutableState.value.copy(sending = false)
            }
        }
    }

    fun saveImageToGallery(message: ChatMessageUi) {
        val bytes = message.imageBytes ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "VolnaMesh-${message.packetId}.webp")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/webp")
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/VolnaMesh")
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        } else {
                            check(ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            ) == PackageManager.PERMISSION_GRANTED) {
                                "Разрешите запись в галерею для сохранения фото."
                            }
                            val directory = File(
                                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                                "VolnaMesh"
                            ).apply { mkdirs() }
                            put(MediaStore.Images.Media.DATA, File(directory, "VolnaMesh-${message.packetId}.webp").absolutePath)
                        }
                    }
                    val uri = context.contentResolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        values
                    ) ?: error("Не удалось создать файл в галерее")
                    try {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            output.write(bytes)
                            output.flush()
                        } ?: error("Не удалось записать фото в галерею")
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                            val completed = ContentValues().apply {
                                put(MediaStore.Images.Media.IS_PENDING, 0)
                            }
                            context.contentResolver.update(uri, completed, null, null)
                        }
                    } catch (exception: Exception) {
                        context.contentResolver.delete(uri, null, null)
                        throw exception
                    }
                }
                mutableState.value = mutableState.value.copy(error = null)
            } catch (exception: Exception) {
                mutableState.value = mutableState.value.copy(
                    error = exception.message ?: "Не удалось сохранить фото"
                )
            }
        }
    }

    private suspend fun persistIncomingImage(packet: MeshPacket, routeLabel: String): Boolean {
        val key = channelKeys.keyFor(packet.channelId) ?: return false
        val bytes = try {
            encryption.open(packet, key).also { image ->
                require(image.size in 12..ImageCompressor.HARD_LIMIT_BYTES) {
                    "Изображение превышает допустимый размер"
                }
                require(
                    image.copyOfRange(0, 4).contentEquals(byteArrayOf(0x52, 0x49, 0x46, 0x46)) &&
                        image.copyOfRange(8, 12).contentEquals(byteArrayOf(0x57, 0x45, 0x42, 0x50))
                ) { "Пакет не содержит WebP-изображение" }
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeByteArray(image, 0, image.size, options)
                require(options.outWidth in 1..ImageCompressor.MAX_SIDE &&
                    options.outHeight in 1..ImageCompressor.MAX_SIDE) { "Недопустимые размеры WebP" }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            val current = mutableState.value
            mutableState.value = current.copy(
                incomingPacketErrors = current.incomingPacketErrors + 1,
                error = "Фото не прошло проверку и было отброшено"
            )
            return true
        }
        return try {
            dao.insert(packet.toEntity(routeLabel))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
    private fun inspectReplyLanguage(message: ChatMessageUi, channelId: Int) {
        if (message.outgoing || message.text.isBlank() ||
            !inspectedReplyLanguageMessageIds.add(message.packetId)
        ) return
        while (inspectedReplyLanguageMessageIds.size > MAX_INSPECTED_LANGUAGE_MESSAGES) {
            inspectedReplyLanguageMessageIds.firstOrNull()?.let(inspectedReplyLanguageMessageIds::remove)
        }
        viewModelScope.launch {
            try {
                val language = withContext(Dispatchers.IO) {
                    translator.detectLanguage(message.text)
                }
                if (language == null || language == "ru") {
                    mutableState.value = mutableState.value.copy(
                        translationNotNeededMessageIds =
                            mutableState.value.translationNotNeededMessageIds + message.packetId
                    )
                } else {
                    rememberReplyLanguage(message.senderId, channelId, message.timestampEpochMillis, language)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                inspectedReplyLanguageMessageIds.remove(message.packetId)
            }
        }
    }

    private fun rememberReplyLanguage(
        senderId: String,
        channelId: Int,
        timestampEpochMillis: Long,
        languageTag: String
    ) {
        if (languageTag.isBlank() || languageTag == "und") return
        val channelPrevious = replyLanguageByChannel[channelId]
        if (channelPrevious == null || timestampEpochMillis >= channelPrevious.first) {
            replyLanguageByChannel[channelId] = timestampEpochMillis to languageTag
        }
        if (senderId != localNodeId) {
            val peerPrevious = replyLanguageByPeer[senderId]
            if (peerPrevious == null || timestampEpochMillis >= peerPrevious.first) {
                replyLanguageByPeer[senderId] = timestampEpochMillis to languageTag
            }
        }
        while (replyLanguageByChannel.size > MAX_REPLY_LANGUAGE_CHANNELS) {
            val oldest = replyLanguageByChannel.minByOrNull { it.value.first }?.key ?: break
            replyLanguageByChannel.remove(oldest)
        }
        while (replyLanguageByPeer.size > MAX_REPLY_LANGUAGE_PEERS) {
            val oldest = replyLanguageByPeer.minByOrNull { it.value.first }?.key ?: break
            replyLanguageByPeer.remove(oldest)
        }
    }

    private suspend fun resolveReplyLanguage(state: ChatUiState): String? {
        val latestIncoming = state.messages.lastOrNull { !it.outgoing && it.text.isNotBlank() } ?: return null
        val cached = if (state.tab == ChatTab.PRIVATE) {
            state.selectedPeerId?.let(replyLanguageByPeer::get)
        } else {
            replyLanguageByChannel[state.channelId]
        }
        if (cached != null && cached.first >= latestIncoming.timestampEpochMillis) return cached.second
        val detected = withContext(Dispatchers.IO) { translator.detectLanguage(latestIncoming.text) }
        if (detected != null) {
            rememberReplyLanguage(
                latestIncoming.senderId,
                state.channelId,
                latestIncoming.timestampEpochMillis,
                detected
            )
        }
        return detected
    }

    fun translateMessage(message: ChatMessageUi) {
        if (message.outgoing || message.text.isBlank() ||
            mutableState.value.translatedMessages.containsKey(message.packetId) ||
            message.packetId in mutableState.value.translationNotNeededMessageIds ||
            message.packetId in mutableState.value.translatingMessageIds
        ) return
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(
                translatingMessageIds = mutableState.value.translatingMessageIds + message.packetId
            )
            try {
                val sourceLanguage = withContext(Dispatchers.IO) {
                    translator.detectLanguage(message.text)
                }
                if (sourceLanguage == null || sourceLanguage == "ru") {
                    mutableState.value = mutableState.value.copy(
                        translationNotNeededMessageIds = mutableState.value.translationNotNeededMessageIds + message.packetId
                    )
                } else {
                    rememberReplyLanguage(message.senderId, mutableState.value.channelId, message.timestampEpochMillis, sourceLanguage)
                    val translated = withContext(Dispatchers.IO) {
                        translator.translateDetectedToRussian(message.text, sourceLanguage)
                    }
                    if (!translated.isNullOrBlank()) {
                        mutableState.value = mutableState.value.copy(
                            translatedMessages = mutableState.value.translatedMessages + (message.packetId to translated),
                            error = null
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                mutableState.value = mutableState.value.copy(
                    error = exception.message ?: "Офлайн-перевод недоступен. Проверьте, загружена ли языковая модель."
                )
            } finally {
                mutableState.value = mutableState.value.copy(
                    translatingMessageIds = mutableState.value.translatingMessageIds - message.packetId
                )
            }
        }
    }

    fun sendDraft() {
        viewModelScope.launch {
            sendMutex.withLock {
                val state = mutableState.value
                val message = state.draft.trim()
                if (message.isEmpty()) return@withLock
                if (transport.effectivePowerProfile.value.effective == PowerProfile.SURVIVAL) {
                    mutableState.value = mutableState.value.copy(
                        error = "Режим «Выживание»: исходящая передача отключена. Приём сообщений и SOS доступны."
                    )
                    return@withLock
                }
                mutableState.value = state.copy(sending = true, error = null)
                try {
                    val recipient = if (state.tab == ChatTab.PRIVATE) {
                        state.selectedPeerId ?: error("Сначала укажи ID собеседника")
                    } else MeshPacket.BROADCAST_RECIPIENT
                    val key = channelKeys.keyFor(state.channelId)
                        ?: error("Канал закрыт: сначала введи пароль")
                    val outgoingText = if (state.translateOutgoingToPeerLanguage) {
                        val targetLanguage = resolveReplyLanguage(state)
                            ?: error("Пока нет определённого языка собеседника. Дождись входящего сообщения на нужном языке.")
                        withContext(Dispatchers.IO) {
                            translator.translate(message, targetLanguage)
                        } ?: error("Не удалось определить язык исходящего текста для перевода.")
                    } else message
                    val packet = encryption.seal(
                        plaintext = ChatTextCodec.encode(outgoingText),
                        key = key,
                        senderId = localNodeId,
                        recipientId = recipient,
                        channelId = state.channelId,
                        payloadType = MeshPayloadType.TEXT
                    )
                    // Room is the source of truth for pending delivery. The packet is
                    // already encrypted and can be retried unchanged after process restart.
                    dao.insert(packet.toEntity("outgoing-pending"))
                    mutableState.value = mutableState.value.copy(draft = "")
                    ensureMeshServiceReady(includeMicrophone = false)
                    val accepted = withContext(Dispatchers.IO) { transport.send(packet) }
                    if (accepted) {
                        dao.markOutgoingPacketAccepted(packet.packetId.toString())
                    } else {
                        mutableState.value = mutableState.value.copy(
                            error = "Сообщение сохранено в исходящих и будет отправлено при появлении связи."
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    mutableState.value = mutableState.value.copy(
                        error = exception.message ?: "Не удалось отправить сообщение"
                    )
                } finally {
                    mutableState.value = mutableState.value.copy(sending = false)
                }
            }
        }
    }

    private fun observeSelectedMessages() {
        val state = mutableState.value
        messageObservationJob?.cancel()
        voiceNoteObservationJob?.cancel()
        if (state.tab == ChatTab.CHANNEL) observeVoiceNotes(state.channelId)
        else mutableState.value = mutableState.value.copy(voiceNotes = emptyList())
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
                ) {
                    val messages = rows.mapNotNull(::toUi)
                    mutableState.value = latest.copy(messages = messages)
                    messages.filter { !it.outgoing && it.text.isNotBlank() }
                        .forEach { inspectReplyLanguage(it, state.channelId) }
                    if (latest.autoTranslateIncoming) {
                        messages.filter { !it.outgoing && it.text.isNotBlank() }
                            .forEach(::translateMessage)
                    }
                }
            }
        }
    }

    /** Restores only complete voice-note sessions from encrypted Room packets. */
    private fun observeVoiceNotes(channelId: Int) {
        voiceNoteObservationJob = viewModelScope.launch {
            dao.observeVoiceNoteSessionKeys(channelId).collect { sessionKeys ->
                val restored = sessionKeys.mapNotNull { sessionKey ->
                    try {
                        val rows = dao.getVoiceNotePackets(sessionKey)
                        if (rows.isEmpty()) return@mapNotNull null
                        val senderId = rows.first().senderId
                        val payloads = rows.mapNotNull { row ->
                            runCatching {
                                val packet = MeshPacketCodec.decode(row.encodedPacket)
                                require(packet.channelId == channelId && packet.senderId == senderId)
                                val key = channelKeys.keyFor(packet.channelId) ?: return@runCatching null
                                encryption.open(packet, key)
                            }.getOrNull()
                        }
                        val snapshot = voiceNoteArchiveRestorer.restore(senderId, channelId, payloads, System.currentTimeMillis())
                            ?: return@mapNotNull null
                        VoiceNoteUi(sessionKey, senderId, rows.minOf { it.timestampEpochMillis },
                            snapshot.durationMillis ?: return@mapNotNull null, snapshot.frames.size)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                val latest = mutableState.value
                if (latest.tab == ChatTab.CHANNEL && latest.channelId == channelId) {
                    mutableState.value = latest.copy(voiceNotes = restored)
                }
            }
        }
    }

    private suspend fun processIncomingPacket(packet: MeshPacket, ingress: MeshTransportId): Boolean {
        val routeLabel = when (ingress) {
            MeshTransportId.BLE -> "Получено через BLE"
            MeshTransportId.WIFI_DIRECT -> "Получено через Wi-Fi Direct"
            MeshTransportId.INTERNET_MQTT -> "Получено через Интернет-мост"
        }
        if (packet.recipientId !in listOf(MeshPacket.BROADCAST_RECIPIENT, localNodeId) ||
            packet.senderId == localNodeId
        ) return true

        // Keep encrypted packets queued until the user supplies the channel key.
        if (packet.payloadType in setOf(MeshPayloadType.TEXT, MeshPayloadType.SOS_BEACON_TEXT, MeshPayloadType.IMAGE_WEBP, MeshPayloadType.VOICE_NOTE, MeshPayloadType.CONTROL) &&
            channelKeys.keyFor(packet.channelId) == null
        ) return false

        return when (packet.payloadType) {
            MeshPayloadType.TEXT -> persistIncoming(packet, routeLabel)
            // The foreground service owns durable SOS/beacon side effects. Keep these
            // inbox rows pending until it has handled the alert and any beacon chat row.
            MeshPayloadType.SOS_BEACON_TEXT, MeshPayloadType.SOS, MeshPayloadType.SOS_BEACON -> false
            MeshPayloadType.IMAGE_WEBP -> persistIncomingImage(packet, routeLabel)
            MeshPayloadType.VOICE_NOTE -> persistIncomingVoiceNote(packet)
            MeshPayloadType.CONTROL -> {
                handleVoiceControl(packet)
                true
            }
            else -> true
        }
    }

    private suspend fun persistIncoming(packet: MeshPacket, routeLabel: String): Boolean {
        val key = channelKeys.keyFor(packet.channelId) ?: return false
        try {
            val clear = encryption.open(packet, key)
            ChatTextCodec.decode(clear)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            val current = mutableState.value
            mutableState.value = current.copy(
                incomingPacketErrors = current.incomingPacketErrors + 1,
                error = "Входящее сообщение не прошло проверку и было отброшено"
            )
            return true
        }
        return try {
            dao.insert(packet.toEntity(routeLabel))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Persist the original authenticated ciphertext, never decoded audio bytes.
     * A deterministic conversation key groups STARTED, frame and FINISHED packets.
     */
    private suspend fun persistIncomingVoiceNote(packet: MeshPacket): Boolean {
        val key = channelKeys.keyFor(packet.channelId) ?: return false
        val plaintext = try {
            encryption.open(packet, key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            reportInvalidVoicePacket()
            return true
        }
        if (plaintext.size < MAGIC_BYTES) {
            reportInvalidVoicePacket()
            return true
        }

        val signalId: Long
        val aborted: Boolean
        try {
            when (ByteBuffer.wrap(plaintext, 0, MAGIC_BYTES).int) {
                VOICE_NOTE_SIGNAL_MAGIC -> {
                    when (val signal = VoiceNoteSignalCodec.decode(plaintext)) {
                        is VoiceNoteSignal.Aborted -> {
                            signalId = signal.sessionId
                            aborted = true
                        }
                        else -> {
                            signalId = signal.sessionId
                            aborted = false
                        }
                    }
                }
                VOICE_FRAME_MAGIC -> {
                    signalId = VoiceFrameCodec.decode(plaintext).sessionId
                    aborted = false
                }
                else -> {
                    reportInvalidVoicePacket()
                    return true
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            reportInvalidVoicePacket()
            return true
        }

        val sessionKey = voiceNoteSessionKey(packet, signalId)
        return try {
            if (aborted) {
                val existingRows = dao.getVoiceNotePackets(sessionKey)
                val existingPayloads = existingRows.mapNotNull { row ->
                    runCatching {
                        val archivedPacket = MeshPacketCodec.decode(row.encodedPacket)
                        require(
                            archivedPacket.channelId == packet.channelId &&
                                archivedPacket.senderId == packet.senderId
                        )
                        encryption.open(archivedPacket, key)
                    }.getOrNull()
                }
                val shouldDelete = voiceNoteArchiveAbortPolicy.shouldDeleteArchive(
                    packet.senderId,
                    packet.channelId,
                    existingPayloads,
                    System.currentTimeMillis()
                )
                if (shouldDelete) {
                    // Persist the encrypted tombstone before acknowledging the inbox row.
                    dao.replaceVoiceNoteArchiveWithAbortTombstone(
                        sessionKey,
                        packet.toVoiceNoteEntity(signalId, aborted = true)
                    )
                }
            } else if (!dao.hasVoiceNoteAbortTombstone(sessionKey)) {
                dao.insert(packet.toVoiceNoteEntity(signalId))
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Room failures must leave the durable inbox row pending for a later retry.
            false
        }
    }

    private fun reportInvalidVoicePacket() {
        val current = mutableState.value
        mutableState.value = current.copy(
            incomingPacketErrors = current.incomingPacketErrors + 1,
            error = "Голосовой пакет не прошёл проверку и был отброшен"
        )
    }

    private fun MeshPacket.toEntity(routeLabel: String): ChatMessageEntity {
        val conversation = if (recipientId == MeshPacket.BROADCAST_RECIPIENT) {
            ""
        } else conversationId(senderId, recipientId)
        return ChatMessageEntity(
            packetId = packetId.toString(),
            channelId = channelId,
            senderId = senderId,
            recipientId = recipientId,
            conversationId = conversation,
            payloadType = payloadType.wireValue,
            timestampEpochMillis = timestampEpochMillis,
            encodedPacket = MeshPacketCodec.encode(this),
            routeLabel = routeLabel
        )
    }

    private fun MeshPacket.toVoiceNoteEntity(
        sessionId: Long,
        aborted: Boolean = false
    ): ChatMessageEntity =
        ChatMessageEntity(
            packetId = packetId.toString(),
            channelId = channelId,
            senderId = senderId,
            recipientId = recipientId,
            conversationId = voiceNoteSessionKey(this, sessionId),
            payloadType = payloadType.wireValue,
            timestampEpochMillis = timestampEpochMillis,
            encodedPacket = MeshPacketCodec.encode(this),
            routeLabel = if (aborted) "voice-note-aborted" else "voice-note"
        )

    private fun voiceNoteSessionKey(packet: MeshPacket, sessionId: Long): String =
        "voice-note:${packet.channelId}:${packet.senderId}:$sessionId"

    private fun toUi(row: ChatMessageEntity): ChatMessageUi? = try {
        val packet = MeshPacketCodec.decode(row.encodedPacket)
        val key = channelKeys.keyFor(packet.channelId) ?: return null
        val clear = encryption.open(packet, key)
        ChatMessageUi(
            packetId = row.packetId,
            senderId = row.senderId,
            text = if (packet.payloadType in setOf(MeshPayloadType.TEXT, MeshPayloadType.SOS_BEACON_TEXT)) ChatTextCodec.decode(clear) else "",
            timestampEpochMillis = row.timestampEpochMillis,
            outgoing = row.senderId == localNodeId,
            routeLabel = when (row.routeLabel) {
                "outgoing-pending" -> "В очереди • ожидает связи"
                else -> row.routeLabel
            },
            imageBytes = clear.takeIf { packet.payloadType == MeshPayloadType.IMAGE_WEBP }
        )
    } catch (_: Exception) {
        null
    }

    private fun conversationId(first: String, second: String): String =
        listOf(first, second).sorted().joinToString(":")

    companion object {
        private const val MAX_INSPECTED_LANGUAGE_MESSAGES = 512
        private const val MAX_REPLY_LANGUAGE_CHANNELS = 128
        private const val MAX_REPLY_LANGUAGE_PEERS = 128
        private const val INCOMING_BATCH_SIZE = 128
        private const val INCOMING_RETRY_INTERVAL_MILLIS = 5_000L
        private const val INCOMING_CLEANUP_INTERVAL_MILLIS = 24 * 60 * 60 * 1_000L
        private const val INCOMING_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1_000L
        private const val NODE_ID_LENGTH = 16
        private const val MAGIC_BYTES = 4
        private const val VOICE_NOTE_SIGNAL_MAGIC = 0x564d4e31 // VMN1
        private const val VOICE_FRAME_MAGIC = 0x564d5632 // VMV2
        private val NODE_ID_REGEX = Regex("[a-f0-9]{16}")
    }
}
