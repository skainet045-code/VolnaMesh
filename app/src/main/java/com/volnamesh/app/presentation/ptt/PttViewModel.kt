package com.volnamesh.app.presentation.ptt

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.crypto.InMemoryChannelKeyProvider
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.data.audio.PttAudioPlayer
import com.volnamesh.app.data.audio.PttAudioRecorder
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.data.transport.ble.BleRadioMode
import com.volnamesh.app.data.transport.wifi.WifiDirectTransport
import com.volnamesh.app.data.transport.mqtt.MqttTopicResolver
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.NetworkMode
import com.volnamesh.app.domain.transport.TransportStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PttUiState(
    val selectedChannelId: Int = 1,
    val pendingPasswordChannelId: Int? = null,
    val audioLevel: Float = 0f,
    val audioLevelDb: Float = -60f,
    val isRecording: Boolean = false,
    val voiceNoteMode: Boolean = false,
    val activeSpeakerId: String? = null,
    val isPlaying: Boolean = false,
    val networkMode: NetworkMode = NetworkMode.OFFLINE_MESH,
    val nearbyNodeCount: Int = 0,
    val connectedBlePeers: Int = 0,
    val bleStatus: TransportStatus = TransportStatus.STOPPED,
    val wifiStatus: TransportStatus = TransportStatus.STOPPED,
    val bridgeRequested: Boolean = true,
    val bridgeActive: Boolean = false,
    val longRangeEnabled: Boolean = true,
    val codedPhySupported: Boolean = false,
    val extendedAdvertisingSupported: Boolean = false,
    val actualPhy: String = "не согласован",
    val errorMessage: String? = null
) {
    val channelLabel: String
        get() = "CH-%02d // MESH".format(selectedChannelId)
}

/** Connects the radio controls directly to the real Mesh transport and audio engines. */
@HiltViewModel
class PttViewModel @Inject constructor(
    private val recorder: PttAudioRecorder,
    private val player: PttAudioPlayer,
    private val transportManager: HybridTransportManager,
    private val bleTransport: BleMeshTransport,
    private val wifiDirectTransport: WifiDirectTransport,
    private val channelKeys: InMemoryChannelKeyProvider,
    private val nodeIdentityStore: NodeIdentityStore
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(
        PttUiState(
            longRangeEnabled = bleTransport.currentRadioMode == BleRadioMode.TURBO,
            codedPhySupported = bleTransport.hardwareCapabilities?.codedPhySupported == true,
            extendedAdvertisingSupported =
                bleTransport.hardwareCapabilities?.extendedAdvertisingSupported == true,
            actualPhy = bleTransport.actualPhy.value,
            connectedBlePeers = bleTransport.peerCount.value,
            nearbyNodeCount = bleTransport.discoveredPeers.value.size,
            bleStatus = bleTransport.state.value,
            wifiStatus = wifiDirectTransport.state.value
        )
    )
    val uiState: StateFlow<PttUiState> = mutableUiState.asStateFlow()

    private val captureMutex = Mutex()
    private val topicResolver = MqttTopicResolver()
    private val nodeId = nodeIdentityStore.getOrCreateNodeId()

    init {
        viewModelScope.launch {
            recorder.audioLevel.collect { level ->
                mutableUiState.update { it.copy(audioLevel = level) }
            }
        }
        viewModelScope.launch {
            recorder.audioLevelDb.collect { levelDb ->
                mutableUiState.update { it.copy(audioLevelDb = levelDb) }
            }
        }
        viewModelScope.launch {
            recorder.isRecording.collect { recording ->
                mutableUiState.update { it.copy(isRecording = recording) }
            }
        }
        viewModelScope.launch {
            recorder.isVoiceNoteMode.collect { voiceNote ->
                mutableUiState.update { it.copy(voiceNoteMode = voiceNote) }
            }
        }
        viewModelScope.launch {
            player.activeSpeaker.collect { speaker ->
                mutableUiState.update { it.copy(activeSpeakerId = speaker) }
            }
        }
        viewModelScope.launch {
            player.isPlaying.collect { playing ->
                mutableUiState.update { it.copy(isPlaying = playing) }
            }
        }
        viewModelScope.launch {
            transportManager.networkMode.collect { mode ->
                mutableUiState.update { it.copy(networkMode = mode) }
            }
        }
        viewModelScope.launch {
            transportManager.bridgeEnabledByUser.collect { enabled ->
                mutableUiState.update { it.copy(bridgeRequested = enabled) }
            }
        }
        viewModelScope.launch {
            transportManager.effectiveBridgeEnabled.collect { enabled ->
                mutableUiState.update { it.copy(bridgeActive = enabled) }
            }
        }
        viewModelScope.launch {
            bleTransport.discoveredPeers.collect { peers ->
                mutableUiState.update { it.copy(nearbyNodeCount = peers.size) }
            }
        }
        viewModelScope.launch {
            bleTransport.peerCount.collect { count ->
                mutableUiState.update { it.copy(connectedBlePeers = count) }
            }
        }
        viewModelScope.launch {
            bleTransport.state.collect { status ->
                mutableUiState.update { it.copy(bleStatus = status) }
            }
        }
        viewModelScope.launch {
            bleTransport.actualPhy.collect { phy ->
                mutableUiState.update { it.copy(actualPhy = phy) }
            }
        }
        viewModelScope.launch {
            wifiDirectTransport.state.collect { status ->
                mutableUiState.update { it.copy(wifiStatus = status) }
            }
        }
    }

    fun requestChannel(channelId: Int) {
        if (channelId !in 1..99) {
            showError("Канал должен быть в диапазоне 01–99.")
            return
        }
        if (recorder.isRecording.value) {
            showError("Сначала отпусти PTT, затем меняй канал.")
            return
        }
        if (channelId == InMemoryChannelKeyProvider.PUBLIC_CHANNEL_ID) {
            activateChannel(channelId)
            return
        }
        val channelName = channelName(channelId)
        val restored = runCatching {
            channelKeys.loadStoredChannelPassword(channelId, channelName)
        }.getOrDefault(false)
        if (restored) {
            activateChannel(channelId)
        } else {
            mutableUiState.update {
                it.copy(pendingPasswordChannelId = channelId, errorMessage = null)
            }
        }
    }

    fun unlockPendingChannel(passphrase: String) {
        val channelId = mutableUiState.value.pendingPasswordChannelId ?: return
        if (passphrase.length < 12) {
            showError("Пароль закрытого канала должен содержать не менее 12 символов.")
            return
        }
        runCatching {
            channelKeys.setClosedChannelPassphrase(
                channelId = channelId,
                channelName = channelName(channelId),
                passphrase = passphrase.toCharArray()
            )
        }.onSuccess {
            activateChannel(channelId)
        }.onFailure { error ->
            showError(error.message ?: "Не удалось открыть закрытый канал.")
        }
    }

    fun dismissPasswordDialog() {
        mutableUiState.update { it.copy(pendingPasswordChannelId = null) }
    }

    private fun activateChannel(channelId: Int) {
        viewModelScope.launch {
            runCatching {
                val topic = if (channelId == InMemoryChannelKeyProvider.PUBLIC_CHANNEL_ID) {
                    topicResolver.resolveOpenChannel()
                } else {
                    val key = requireNotNull(channelKeys.keyFor(channelId)) {
                        "Канал не разблокирован."
                    }
                    topicResolver.resolveClosedChannel(channelName(channelId), key)
                }
                transportManager.updateChannelTopics(mapOf(channelId to topic))
            }.onSuccess {
                mutableUiState.update {
                    it.copy(
                        selectedChannelId = channelId,
                        pendingPasswordChannelId = null,
                        errorMessage = null
                    )
                }
            }.onFailure { error ->
                showError(error.message ?: "Не удалось переключить Mesh-канал.")
            }
        }
    }

    fun setLongRangeEnabled(enabled: Boolean) {
        runCatching {
            bleTransport.setRadioMode(if (enabled) BleRadioMode.TURBO else BleRadioMode.ECO)
        }.onSuccess {
            mutableUiState.update { it.copy(longRangeEnabled = enabled, errorMessage = null) }
        }.onFailure { error ->
            showError(error.message ?: "Не удалось изменить режим BLE.")
        }
    }

    fun setInternetBridgeEnabled(enabled: Boolean) {
        transportManager.setBridgeEnabled(enabled)
    }

    suspend fun beginPushToTalk(): Boolean = captureMutex.withLock {
        if (recorder.isRecording.value) return@withLock true
        val channelId = mutableUiState.value.selectedChannelId
        runCatching { recorder.startPushToTalk(channelId) }
            .onFailure { error ->
                showError(error.message ?: "Не удалось запустить передачу голоса.")
            }
            .getOrElse { false }
    }

    suspend fun endPushToTalk() = captureMutex.withLock {
        if (!recorder.isRecording.value) return@withLock
        runCatching { recorder.stop() }
            .onFailure { error ->
                showError(error.message ?: "Не удалось остановить передачу голоса.")
            }
    }

    fun clearError() {
        mutableUiState.update { it.copy(errorMessage = null) }
    }

    private fun showError(message: String) {
        mutableUiState.update { it.copy(errorMessage = message) }
    }

    private fun channelName(channelId: Int): String = "CH-%02d".format(channelId)
}
