package com.volnamesh.app.ui.screens.settings

import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.identity.LocalProfileStore
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.data.settings.AppSettingsStore
import com.volnamesh.app.data.translation.OfflineTranslatorManager
import com.volnamesh.app.data.translation.LanguageModelState
import com.volnamesh.app.service.MeshForegroundService
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.util.LocalApkHttpServer
import com.volnamesh.app.util.HotspotRequiredException
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ProfileUiState(
    val callSign: String = "",
    val nodeId: String = "",
    val shareUrl: String? = null,
    val error: String? = null,
    val sharing: Boolean = false,
    val saved: Boolean = false,
    val bridgeEnabled: Boolean = true,
    val hotspotRequired: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val autoTranslateIncoming: Boolean = false,
    val translateOutgoingToEnglish: Boolean = false,
    val batteryBeaconEnabled: Boolean = false,
    val languageModels: Map<String, LanguageModelState> = emptyMap()
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileStore: LocalProfileStore,
    identityStore: NodeIdentityStore,
    private val transportManager: HybridTransportManager,
    private val settings: AppSettingsStore,
    private val translator: OfflineTranslatorManager
) : ViewModel() {
    private val localServer = LocalApkHttpServer(context)
    private val mutableState = MutableStateFlow(
        ProfileUiState(
            callSign = profileStore.callSign().orEmpty(),
            nodeId = identityStore.getOrCreateNodeId(),
            batteryOptimizationIgnored = context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
        )
    )
    val uiState: StateFlow<ProfileUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            transportManager.bridgeEnabledByUser.collect { enabled ->
                mutableState.value = mutableState.value.copy(bridgeEnabled = enabled)
            }
        }
        viewModelScope.launch {
            settings.autoTranslateIncoming.collect { enabled ->
                mutableState.value = mutableState.value.copy(autoTranslateIncoming = enabled)
            }
        }
        viewModelScope.launch {
            settings.translateOutgoingToEnglish.collect { enabled ->
                mutableState.value = mutableState.value.copy(translateOutgoingToEnglish = enabled)
            }
        }
        viewModelScope.launch {
            settings.batteryBeaconEnabled.collect { enabled ->
                mutableState.value = mutableState.value.copy(batteryBeaconEnabled = enabled)
            }
        }
        viewModelScope.launch {
            translator.modelStates.collect { models ->
                mutableState.value = mutableState.value.copy(languageModels = models)
            }
        }
        viewModelScope.launch { runCatching { translator.refreshDownloadedModels() } }
    }

    fun refreshBatteryOptimizationStatus() {
        val ignored = context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true
        mutableState.value = mutableState.value.copy(batteryOptimizationIgnored = ignored)
    }

    fun reportError(message: String) {
        mutableState.value = mutableState.value.copy(error = message)
    }

    fun setAutoTranslateIncoming(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoTranslateIncoming(enabled) }
    }

    fun setTranslateOutgoingToEnglish(enabled: Boolean) {
        viewModelScope.launch { settings.setTranslateOutgoingToEnglish(enabled) }
    }

    fun setBatteryBeaconEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.setBatteryBeaconEnabled(enabled)
            if (enabled && MeshForegroundService.isRunning) {
                context.startService(MeshForegroundService.createCheckBatteryIntent(context))
            }
        }
    }

    fun downloadLanguageModel(languageTag: String) {
        viewModelScope.launch {
            runCatching { translator.downloadLanguageModel(languageTag) }
                .onFailure { error ->
                    mutableState.value = mutableState.value.copy(
                        error = "Не удалось загрузить модель $languageTag: ${error.message ?: "ошибка сети"}"
                    )
                }
        }
    }

    fun setBridgeEnabled(enabled: Boolean) {
        transportManager.setBridgeEnabled(enabled)
    }

    fun updateCallSign(value: String) {
        mutableState.value = mutableState.value.copy(callSign = value.take(32), saved = false)
    }

    fun saveCallSign() {
        runCatching { profileStore.saveCallSign(mutableState.value.callSign) }
            .onSuccess { mutableState.value = mutableState.value.copy(saved = true, error = null) }
            .onFailure { mutableState.value = mutableState.value.copy(error = it.message ?: "Не удалось сохранить позывной") }
    }

    fun startLocalApkShare() {
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(sharing = true, error = null)
            runCatching { withContext(Dispatchers.IO) { localServer.start() } }
                .onSuccess { url -> mutableState.value = mutableState.value.copy(shareUrl = url, hotspotRequired = false, error = null) }
                .onFailure { exception ->
                    mutableState.value = mutableState.value.copy(
                        error = exception.message ?: "Не удалось запустить локальный сервер",
                        hotspotRequired = exception is HotspotRequiredException
                    )
                }
            mutableState.value = mutableState.value.copy(sharing = false)
        }
    }

    fun dismissHotspotDialog() {
        mutableState.value = mutableState.value.copy(hotspotRequired = false)
    }

    fun stopLocalApkShare() {
        viewModelScope.launch(Dispatchers.IO) { localServer.stop() }
        mutableState.value = mutableState.value.copy(shareUrl = null)
    }

    override fun onCleared() {
        localServer.stop()
        super.onCleared()
    }
}
