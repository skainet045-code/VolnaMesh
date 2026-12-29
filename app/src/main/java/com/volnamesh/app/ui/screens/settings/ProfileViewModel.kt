package com.volnamesh.app.ui.screens.settings

import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.identity.LocalProfileStore
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.core.nostr.NostrProfilePublisher
import com.volnamesh.app.core.nostr.NostrIdentityStore
import com.volnamesh.app.data.settings.AppSettingsStore
import com.volnamesh.app.data.translation.OfflineTranslatorManager
import com.volnamesh.app.data.translation.LanguageModelState
import com.volnamesh.app.service.MeshForegroundService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfileUiState(
    val callSign: String = "",
    val nodeId: String = "",
    val nickname: String = "",
    val publicAbout: String = "",
    val profilePublishStatus: String? = null,
    val publicNpub: String = "",
    val encryptedBackup: String = "",
    val backupStatus: String? = null,
    val error: String? = null,
    val saved: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val autoTranslateIncoming: Boolean = false,
    val translateOutgoingToPeerLanguage: Boolean = false,
    val batteryBeaconEnabled: Boolean = false,
    val languageModels: Map<String, LanguageModelState> = emptyMap()
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileStore: LocalProfileStore,
    identityStore: NodeIdentityStore,
    private val nostrIdentityStore: NostrIdentityStore,
    private val settings: AppSettingsStore,
    private val translator: OfflineTranslatorManager,
    private val profilePublisher: NostrProfilePublisher
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        ProfileUiState(
            callSign = profileStore.callSign().orEmpty(),
            nodeId = identityStore.getOrCreateNodeId(),
            nickname = profileStore.nickname().orEmpty(),
            publicNpub = nostrIdentityStore.publicKeyNpub(),
            batteryOptimizationIgnored = context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
        )
    )
    val uiState: StateFlow<ProfileUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            settings.autoTranslateIncoming.collect { enabled ->
                mutableState.value = mutableState.value.copy(autoTranslateIncoming = enabled)
            }
        }
        viewModelScope.launch {
            settings.translateOutgoingToPeerLanguage.collect { enabled ->
                mutableState.value = mutableState.value.copy(translateOutgoingToPeerLanguage = enabled)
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

    fun setTranslateOutgoingToPeerLanguage(enabled: Boolean) {
        viewModelScope.launch { settings.setTranslateOutgoingToPeerLanguage(enabled) }
    }

    fun setBatteryBeaconEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.setBatteryBeaconEnabled(enabled)
            if (enabled) {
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

    fun updateCallSign(value: String) {
        mutableState.value = mutableState.value.copy(callSign = value.take(32), saved = false)
    }

    fun saveCallSign() {
        runCatching { profileStore.saveCallSign(mutableState.value.callSign) }
            .onSuccess { mutableState.value = mutableState.value.copy(saved = true, error = null) }
            .onFailure { mutableState.value = mutableState.value.copy(error = it.message ?: "Не удалось сохранить позывной") }
    }

    fun updateNickname(value: String) {
        mutableState.value = mutableState.value.copy(
            nickname = value.take(24),
            profilePublishStatus = null,
            error = null
        )
    }

    fun updatePublicAbout(value: String) {
        mutableState.value = mutableState.value.copy(
            publicAbout = value.take(160),
            profilePublishStatus = null
        )
    }

    fun saveNickname() {
        runCatching { profileStore.saveNickname(mutableState.value.nickname) }
            .onSuccess {
                mutableState.value = mutableState.value.copy(
                    nickname = profileStore.nickname().orEmpty(),
                    profilePublishStatus = "Ник сохранён только на этом устройстве.",
                    error = null
                )
            }
            .onFailure {
                mutableState.value = mutableState.value.copy(
                    error = it.message ?: "Не удалось сохранить ник"
                )
            }
    }

    fun createEncryptedIdentityBackup(passphrase: String) {
        val secret = passphrase.toCharArray()
        runCatching { nostrIdentityStore.createEncryptedBackup(secret) }
            .onSuccess { backup ->
                mutableState.value = mutableState.value.copy(
                    encryptedBackup = backup,
                    backupStatus = "Зашифрованная резервная копия создана. Сохраните её вне телефона.",
                    error = null
                )
            }
            .onFailure {
                mutableState.value = mutableState.value.copy(
                    backupStatus = null,
                    error = it.message ?: "Не удалось создать резервную копию"
                )
            }
            .also { secret.fill('\u0000') }
    }

    fun restoreEncryptedIdentityBackup(backup: String, passphrase: String) {
        val secret = passphrase.toCharArray()
        runCatching { nostrIdentityStore.restoreEncryptedBackup(backup.trim(), secret) }
            .onSuccess {
                mutableState.value = mutableState.value.copy(
                    publicNpub = nostrIdentityStore.publicKeyNpub(),
                    encryptedBackup = "",
                    backupStatus = "Аккаунт восстановлен. Проверьте совпадение публичного npub.",
                    error = null
                )
            }
            .onFailure {
                mutableState.value = mutableState.value.copy(
                    backupStatus = null,
                    error = it.message ?: "Не удалось восстановить аккаунт"
                )
            }
            .also { secret.fill('\u0000') }
    }

    fun publishPublicProfile() {
        val current = mutableState.value
        runCatching {
            profileStore.saveNickname(current.nickname)
            profilePublisher.publishNickname(current.nickname, current.publicAbout)
        }.onSuccess { result ->
            val status = if (result.relaySendAttempts > 0) {
                "Событие ${result.eventId} отправлено в ${result.relaySendAttempts} подключённых релеев. Это ещё не подтверждение приёма."
            } else {
                "Нет подключённых релеев. Ник сохранён локально; публикацию можно повторить позже."
            }
            mutableState.value = mutableState.value.copy(
                nickname = profileStore.nickname().orEmpty(),
                profilePublishStatus = status,
                error = null
            )
        }.onFailure {
            mutableState.value = mutableState.value.copy(
                error = it.message ?: "Не удалось опубликовать профиль"
            )
        }
    }
}
