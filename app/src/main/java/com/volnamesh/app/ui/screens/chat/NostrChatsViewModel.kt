package com.volnamesh.app.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.nostr.NostrEventIngestor
import com.volnamesh.app.core.nostr.NostrIdentityStore
import com.volnamesh.app.core.nostr.NostrNip17Sender
import com.volnamesh.app.core.nostr.NostrRelayPool
import com.volnamesh.app.core.nostr.NostrConnectionStatus
import kotlinx.coroutines.flow.MutableStateFlow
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
    val relayStatus: NostrConnectionStatus = NostrConnectionStatus.SEARCHING,
    val sending: Boolean = false,
    val error: String? = null,
    val deliveryInfo: String? = null
)

@HiltViewModel
class NostrChatsViewModel @Inject constructor(
    private val identityStore: NostrIdentityStore,
    private val relayPool: NostrRelayPool,
    private val ingestor: NostrEventIngestor,
    private val sender: NostrNip17Sender,
    private val eventDao: MessengerEventDao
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
            ingestor.incomingRumors.collect { rumor ->
                val current = mutableState.value
                if (current.messages.none { it.id == rumor.id }) {
                    mutableState.value = current.copy(
                        messages = (current.messages + NostrChatMessageUi(
                            id = rumor.id,
                            peerPubkey = rumor.pubkey,
                            text = rumor.content,
                            createdAtSeconds = rumor.createdAtSeconds,
                            outgoing = false
                        )).sortedBy { it.createdAtSeconds }
                    )
                }
            }
        }
        viewModelScope.launch {
            ingestor.incomingLegacyMessages.collect { message ->
                val current = mutableState.value
                if (current.messages.none { it.id == message.eventId }) {
                    mutableState.value = current.copy(
                        messages = (current.messages + NostrChatMessageUi(
                            id = message.eventId,
                            peerPubkey = message.senderPubkey,
                            text = message.plaintext,
                            createdAtSeconds = message.createdAtSeconds,
                            outgoing = false
                        )).sortedBy { it.createdAtSeconds }
                    )
                }
            }
        }
    }

    fun updateRecipient(value: String) {
        mutableState.value = mutableState.value.copy(
            recipientPublicKey = value.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(64),
            error = null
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
                val latest = mutableState.value
                mutableState.value = latest.copy(
                    draft = "",
                    messages = (latest.messages + NostrChatMessageUi(
                        id = result.eventId,
                        peerPubkey = recipient.lowercase(),
                        text = message,
                        createdAtSeconds = System.currentTimeMillis() / 1000L,
                        outgoing = true
                    )).sortedBy { it.createdAtSeconds },
                    deliveryInfo = if (result.relaysAccepted > 0) {
                        "Передано в WebSocket ${result.relaysAccepted} relay; доставка адресату не подтверждена."
                    } else {
                        "Сообщение сохранено локально, но сейчас нет relay, принявшего отправку."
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
