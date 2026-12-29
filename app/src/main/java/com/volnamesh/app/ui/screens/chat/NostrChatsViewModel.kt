package com.volnamesh.app.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.nostr.NostrEventIngestor
import com.volnamesh.app.core.nostr.NostrIdentityStore
import com.volnamesh.app.core.nostr.NostrNip17Sender
import com.volnamesh.app.core.nostr.NostrRelayPool
import com.volnamesh.app.core.nostr.NostrConnectionStatus
import com.volnamesh.app.core.nostr.NostrRelayConnection
import com.volnamesh.app.core.nostr.NostrPublicProfile
import com.volnamesh.app.core.nostr.NostrPublicProfileLookup
import com.volnamesh.app.core.nostr.DefaultNetworkConfig
import com.volnamesh.app.data.settings.AppSettingsStore
import com.volnamesh.app.data.messenger.MessengerEventDao
import com.volnamesh.app.data.messenger.MessengerHistoryEntity
import com.volnamesh.app.data.messenger.MessengerContactEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import dagger.hilt.android.lifecycle.HiltViewModel

data class NostrChatMessageUi(
    val id: String,
    val peerPubkey: String,
    val text: String,
    val createdAtSeconds: Long,
    val outgoing: Boolean
)

data class NostrChatsUiState(
    val publicKey: String = "",
    val recipientPublicKey: String = "",
    val draft: String = "",
    val messages: List<NostrChatMessageUi> = emptyList(),
    val conversations: List<NostrConversationPreview> = emptyList(),
    val contacts: List<MessengerContactEntity> = emptyList(),
    val profileLookupInput: String = "",
    val profileLookup: NostrPublicProfile? = null,
    val profileLookupLoading: Boolean = false,
    val profileLookupError: String? = null,
    val relayStatus: NostrConnectionStatus = NostrConnectionStatus.SEARCHING,
    val sending: Boolean = false,
    val error: String? = null,
    val deliveryInfo: String? = null,
    val relayConnections: List<NostrRelayConnection> = emptyList(),
    val pendingOutboxCount: Int = 0,
    val relayAcceptedOutboxCount: Int = 0,
    val relayInput: String = "",
    val relayError: String? = null
)

@HiltViewModel
class NostrChatsViewModel @Inject constructor(
    private val identityStore: NostrIdentityStore,
    private val relayPool: NostrRelayPool,
    private val ingestor: NostrEventIngestor,
    private val sender: NostrNip17Sender,
    private val eventDao: MessengerEventDao,
    private val settings: AppSettingsStore,
    private val profileLookup: NostrPublicProfileLookup
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        NostrChatsUiState(publicKey = identityStore.publicKeyHex())
    )
    val uiState: StateFlow<NostrChatsUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            relayPool.status.collect { status ->
                mutableState.value = mutableState.value.copy(relayStatus = status)
            }
        }
        viewModelScope.launch {
            relayPool.connections.collect { relays ->
                mutableState.value = mutableState.value.copy(relayConnections = relays)
            }
        }
        viewModelScope.launch {
            eventDao.observeContacts().collect { contacts ->
                mutableState.value = mutableState.value.copy(contacts = contacts)
            }
        }
        viewModelScope.launch {
            eventDao.observeOutboxStatusCounts().collect { counts ->
                mutableState.value = mutableState.value.copy(
                    pendingOutboxCount = counts.firstOrNull { it.status == "PENDING" }?.count ?: 0,
                    relayAcceptedOutboxCount = counts.firstOrNull { it.status == "ACCEPTED" }?.count ?: 0
                )
            }
        }
        viewModelScope.launch {
            eventDao.observeHistory().collect { stored ->
                val messages = stored.mapNotNull { item ->
                    runCatching {
                        NostrChatMessageUi(
                            id = item.messageId,
                            peerPubkey = item.peerPubkey,
                            text = identityStore.decryptLocalHistory(item.encryptedText),
                            createdAtSeconds = item.createdAtSeconds,
                            outgoing = item.outgoing
                        )
                    }.getOrNull()
                }
                mutableState.value = mutableState.value.copy(
                    messages = messages,
                    conversations = NostrConversationPreviewMapper.map(messages)
                )
            }
        }
        viewModelScope.launch {
            ingestor.incomingRumors.collect { rumor ->
                eventDao.insertHistory(
                    MessengerHistoryEntity(
                        messageId = rumor.id,
                        peerPubkey = rumor.pubkey,
                        createdAtSeconds = rumor.createdAtSeconds,
                        outgoing = false,
                        encryptedText = identityStore.encryptLocalHistory(rumor.content)
                    )
                )
            }
        }
        viewModelScope.launch {
            ingestor.incomingLegacyMessages.collect { message ->
                eventDao.insertHistory(
                    MessengerHistoryEntity(
                        messageId = message.eventId,
                        peerPubkey = message.senderPubkey,
                        createdAtSeconds = message.createdAtSeconds,
                        outgoing = false,
                        encryptedText = identityStore.encryptLocalHistory(message.plaintext)
                    )
                )
            }
        }
    }

    fun updateProfileLookupInput(value: String) {
        mutableState.value = mutableState.value.copy(
            profileLookupInput = value.trim().take(128),
            profileLookup = null,
            profileLookupError = null
        )
    }

    fun lookupScannedProfile(rawValue: String) {
        val normalized = rawValue.trim()
            .removePrefix("nostr:")
            .removePrefix("web+nostr:")
            .trim()
        mutableState.value = mutableState.value.copy(
            profileLookupInput = normalized.take(128),
            profileLookup = null,
            profileLookupError = null
        )
        lookupPublicProfile()
    }

    fun lookupPublicProfile() {
        val input = mutableState.value.profileLookupInput.trim()
        if (input.isBlank()) return
        mutableState.value = mutableState.value.copy(
            profileLookupLoading = true,
            profileLookup = null,
            profileLookupError = null
        )
        viewModelScope.launch {
            try {
                val profile = profileLookup.lookup(input)
                mutableState.value = mutableState.value.copy(
                    profileLookup = profile,
                    profileLookupError = if (profile == null) {
                        "Профиль не найден в подключённых релеях. Проверь npub и доступность релеев."
                    } else null
                )
            } catch (error: Exception) {
                mutableState.value = mutableState.value.copy(
                    profileLookupError = error.message ?: "Не удалось выполнить поиск профиля."
                )
            } finally {
                mutableState.value = mutableState.value.copy(profileLookupLoading = false)
            }
        }
    }

    fun addLookedUpProfile() {
        val profile = mutableState.value.profileLookup ?: return
        viewModelScope.launch {
            runCatching {
                eventDao.putContact(
                    MessengerContactEntity(
                        pubkey = profile.pubkeyHex,
                        relayHint = null,
                        petname = profile.nickname,
                        updatedAtSeconds = profile.updatedAtSeconds,
                        sourceEventId = profile.eventId
                    )
                )
            }.onSuccess {
                mutableState.value = mutableState.value.copy(
                    recipientPublicKey = profile.pubkeyHex,
                    deliveryInfo = "Контакт сохранён на этом устройстве."
                )
            }.onFailure { error ->
                mutableState.value = mutableState.value.copy(
                    profileLookupError = error.message ?: "Не удалось сохранить контакт."
                )
            }
        }
    }

    fun clearSelectedConversation() {
        mutableState.value = mutableState.value.copy(
            recipientPublicKey = "",
            error = null,
            deliveryInfo = null
        )
    }

    fun selectContact(pubkey: String) {
        if (!pubkey.matches(Regex("[0-9a-fA-F]{64}"))) return
        mutableState.value = mutableState.value.copy(
            recipientPublicKey = pubkey.lowercase(),
            error = null,
            deliveryInfo = null
        )
    }

    fun updateRelayInput(value: String) {
        mutableState.value = mutableState.value.copy(relayInput = value.take(512), relayError = null)
    }

    fun addRelay() {
        val current = mutableState.value
        val normalized = DefaultNetworkConfig.normalizeRelayUrl(current.relayInput)
        if (normalized == null) {
            mutableState.value = current.copy(relayError = "Нужен корректный адрес wss://… без логина и пароля.")
            return
        }
        viewModelScope.launch {
            runCatching {
                settings.setNostrRelays(settings.nostrRelays.first() + normalized)
            }.onSuccess {
                mutableState.value = mutableState.value.copy(relayInput = "", relayError = null)
            }.onFailure { error ->
                mutableState.value = mutableState.value.copy(relayError = error.message ?: "Не удалось сохранить relay.")
            }
        }
    }

    fun removeRelay(url: String) {
        viewModelScope.launch {
            runCatching {
                settings.setNostrRelays(settings.nostrRelays.first().filterNot { it == url })
            }.onFailure { error ->
                mutableState.value = mutableState.value.copy(relayError = error.message ?: "Не удалось удалить relay.")
            }
        }
    }

    fun updateRecipient(value: String) {
        mutableState.value = mutableState.value.copy(
            recipientPublicKey = value.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(64),
            error = null,
            deliveryInfo = null
        )
    }

    fun updateDraft(value: String) {
        mutableState.value = mutableState.value.copy(draft = value.take(4_000))
    }

    fun send() {
        val current = mutableState.value
        val recipient = current.recipientPublicKey
        val message = current.draft.trim()
        if (!recipient.matches(Regex("[0-9a-fA-F]{64}"))) {
            mutableState.value = current.copy(error = "Укажи публичный ключ получателя — 64 hex-символа.")
            return
        }
        if (message.isEmpty() || current.sending) return

        mutableState.value = current.copy(sending = true, error = null, deliveryInfo = null)
        viewModelScope.launch {
            try {
                val result = sender.sendMessage(recipient, message)
                eventDao.insertHistory(
                    MessengerHistoryEntity(
                        messageId = result.eventId,
                        peerPubkey = recipient.lowercase(),
                        createdAtSeconds = System.currentTimeMillis() / 1000L,
                        outgoing = true,
                        encryptedText = identityStore.encryptLocalHistory(message)
                    )
                )
                mutableState.value = mutableState.value.copy(
                    draft = "",
                    deliveryInfo = if (result.relaysAccepted > 0) {
                        "Relay подтвердил принятие события NIP-01 OK; доставка адресату всё ещё не подтверждена."
                    } else {
                        "Нет подтверждения NIP-01 OK. Событие могло уйти в сеть, но принятие relay не подтверждено."
                    }
                )
            } catch (error: Exception) {
                mutableState.value = mutableState.value.copy(
                    error = error.message ?: "Не удалось отправить Nostr-сообщение."
                )
            } finally {
                mutableState.value = mutableState.value.copy(sending = false)
            }
        }
    }
}
