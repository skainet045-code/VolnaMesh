package com.volnamesh.app.ui.screens.radio

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.crypto.ChannelKeyDerivation
import com.volnamesh.app.core.crypto.InMemoryChannelKeyProvider
import com.volnamesh.app.core.identity.LocalProfileStore
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.data.audio.PttAudioPlayer
import com.volnamesh.app.data.audio.PttAudioRecorder
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.data.transport.ble.BleRadioMode
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.NetworkMode
import com.volnamesh.app.service.MeshForegroundService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private data class AudioUiSnapshot(
    val level: Float,
    val levelDb: Float,
    val transmitting: Boolean,
    val receiving: Boolean,
    val speaker: String?
)

data class RadioUiState(
    val channelId: Int = 1,
    val networkMode: NetworkMode = NetworkMode.OFFLINE_MESH,
    val nearbyPeerCount: Int = 0,
    val audioLevel: Float = 0f,
    val audioLevelDb: Float = -60f,
    val isTransmitting: Boolean = false,
    val isReceiving: Boolean = false,
    val activeSpeakerId: String? = null,
    val bridgeEnabled: Boolean = true,
    val longRangeEnabled: Boolean = true,
    val codedPhySupported: Boolean = false,
    val extendedAdvertisingSupported: Boolean = false,
    val actualPhy: String = "не согласован",
    val nodeId: String = "",
    val callSign: String = "",
    val passwordDialogVisible: Boolean = false,
    val pendingChannelId: Int? = null,
    val errorMessage: String? = null,
    val infoMessage: String? = null
)

@HiltViewModel
class RadioViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transportManager: HybridTransportManager,
    private val bleTransport: BleMeshTransport,
    private val recorder: PttAudioRecorder,
    private val player: PttAudioPlayer,
    private val channelKeys: InMemoryChannelKeyProvider,
    private val identityStore: NodeIdentityStore,
    private val profileStore: LocalProfileStore
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        RadioUiState(
            longRangeEnabled = bleTransport.currentRadioMode == BleRadioMode.TURBO,
            codedPhySupported = bleTransport.hardwareCapabilities?.codedPhySupported == true,
            extendedAdvertisingSupported =
                bleTransport.hardwareCapabilities?.extendedAdvertisingSupported == true,
            actualPhy = bleTransport.actualPhy.value,
            nodeId = identityStore.getOrCreateNodeId(),
            callSign = profileStore.callSign().orEmpty()
        )
    )
    val uiState: StateFlow<RadioUiState> = mutableState.asStateFlow()
    private val pttLifecycleMutex = Mutex()

    init {
        viewModelScope.launch {
            combine(
                transportManager.networkMode,
                bleTransport.nearbyPeers,
                transportManager.bridgeEnabledByUser
            ) { networkMode, peers, bridgeEnabled ->
                Triple(networkMode, peers.size, bridgeEnabled)
            }.collect { (networkMode, peerCount, bridgeEnabled) ->
                mutableState.update {
                    it.copy(
                        networkMode = networkMode,
                        nearbyPeerCount = peerCount,
                        bridgeEnabled = bridgeEnabled
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(
                recorder.audioLevel,
                recorder.audioLevelDb,
                recorder.isRecording,
                player.isPlaying,
                player.activeSpeaker
            ) { level, levelDb, transmitting, receiving, speaker ->
                AudioUiSnapshot(level, levelDb, transmitting, receiving, speaker)
            }.collect { audio ->
                mutableState.update {
                    it.copy(
                        audioLevel = audio.level,
                        audioLevelDb = audio.levelDb,
                        isTransmitting = audio.transmitting,
                        isReceiving = audio.receiving,
                        activeSpeakerId = audio.speaker
                    )
                }
            }
        }
        viewModelScope.launch {
            bleTransport.actualPhy.collect { phy ->
                mutableState.update { it.copy(actualPhy = phy) }
            }
        }
    }

    fun refreshProfile() {
        mutableState.update { it.copy(callSign = profileStore.callSign().orEmpty()) }
    }

    fun selectChannel(channelId: Int) {
        if (channelId !in 1..99) return
        if (channelId == 1) {
            updateChannelTopic(1, "volnamesh/v1/ch/public")
            return
        }
        if (channelKeys.keyFor(channelId) != null) {
            val topic = privateTopic(channelId)
            updateChannelTopic(channelId, topic)
        } else {
            mutableState.update {
                it.copy(
                    pendingChannelId = channelId,
                    passwordDialogVisible = true,
                    errorMessage = null
                )
            }
        }
    }

    fun dismissPasswordDialog() {
        mutableState.update {
            it.copy(passwordDialogVisible = false, pendingChannelId = null)
        }
    }

    fun unlockChannel(passphrase: String) {
        val channelId = mutableState.value.pendingChannelId ?: return
        viewModelScope.launch {
            try {
                require(passphrase.length >= ChannelKeyDerivation.MIN_PASSPHRASE_LENGTH) {
                    "Пароль закрытого канала должен содержать не менее 12 символов."
                }
                channelKeys.setClosedChannelPassphrase(
                    channelId = channelId,
                    channelName = "channel-$channelId",
                    passphrase = passphrase.toCharArray()
                )
                transportManager.updateChannelTopics(mapOf(channelId to privateTopic(channelId)))
                mutableState.update {
                    it.copy(
                        channelId = channelId,
                        passwordDialogVisible = false,
                        pendingChannelId = null,
                        errorMessage = null,
                        infoMessage = "Канал CH-${channelId.toString().padStart(2, '0')} разблокирован на этом устройстве."
                    )
                }
            } catch (exception: Exception) {
                mutableState.update { it.copy(errorMessage = exception.message ?: "Не удалось открыть канал.") }
            }
        }
    }

    private fun privateTopic(channelId: Int): String {
        val key = requireNotNull(channelKeys.keyFor(channelId))
        val hash = ChannelKeyDerivation.topicId("channel-$channelId", key)
        return "volnamesh/v1/ch/$hash"
    }

    private fun updateChannelTopic(channelId: Int, topic: String) {
        viewModelScope.launch {
            try {
                transportManager.updateChannelTopics(mapOf(channelId to topic))
                mutableState.update {
                    it.copy(
                        channelId = channelId,
                        passwordDialogVisible = false,
                        pendingChannelId = null,
                        errorMessage = null,
                        infoMessage = null
                    )
                }
            } catch (exception: Exception) {
                mutableState.update { it.copy(errorMessage = exception.message ?: "Не удалось переключить канал.") }
            }
        }
    }

    fun setLongRangeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            runCatching {
                bleTransport.setRadioMode(if (enabled) BleRadioMode.TURBO else BleRadioMode.ECO)
            }.onSuccess {
                mutableState.update { it.copy(longRangeEnabled = enabled, errorMessage = null) }
            }.onFailure { error ->
                mutableState.update { it.copy(errorMessage = error.message ?: "Не удалось изменить BLE-режим.") }
            }
        }
    }

    fun setBridgeEnabled(enabled: Boolean) {
        transportManager.setBridgeEnabled(enabled)
    }

    fun startMeshService() {
        runCatching {
            ContextCompat.startForegroundService(
                context,
                MeshForegroundService.createStartIntent(context)
            )
        }.onFailure { exception ->
            mutableState.update {
                it.copy(errorMessage = exception.message ?: "Не удалось запустить Mesh-службу.")
            }
        }
    }

    /**
     * Suspends until AudioRecord has either started or failed. The caller must not
     * wait for pointer release before this method returns.
     */
    suspend fun startPushToTalk(): Boolean = pttLifecycleMutex.withLock {
        if (recorder.isRecording.value) return@withLock false
        runCatching { recorder.startPushToTalk(mutableState.value.channelId) }
            .onFailure { exception ->
                mutableState.update {
                    it.copy(errorMessage = exception.message ?: "Не удалось открыть микрофон.")
                }
            }
            .getOrElse { false }
    }

    /** Serialized with start so a fast release cannot overtake AudioRecord startup. */
    suspend fun stopPushToTalk() {
        pttLifecycleMutex.withLock {
            if (!recorder.isRecording.value) return@withLock
            runCatching { recorder.stop() }.onFailure { exception ->
                mutableState.update {
                    it.copy(errorMessage = exception.message ?: "Не удалось завершить передачу.")
                }
            }
        }
    }

    fun clearMessages() {
        mutableState.update { it.copy(errorMessage = null, infoMessage = null) }
    }
}
