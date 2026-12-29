package com.volnamesh.app.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.nostr.NostrEventIngestor
import com.volnamesh.app.core.nostr.NostrIdentityStore
import com.volnamesh.app.core.nostr.NostrSchnorr
import com.volnamesh.app.core.nostr.NostrGroupInvite
import com.volnamesh.app.core.nostr.NostrGroupInviteCodec
import com.volnamesh.app.core.nostr.NostrGroupInviteResponse
import com.volnamesh.app.core.nostr.NostrGroupInviteResponseCodec
import com.volnamesh.app.core.nostr.GroupEpochKeyManager
import com.volnamesh.app.core.nostr.NostrGroupEpochKeyBundleCodec
import com.volnamesh.app.core.nostr.NostrGroupEpochKeyBundle
import com.volnamesh.app.core.nostr.NostrGroupEpochKeyEnvelope
import com.volnamesh.app.core.nostr.NostrGroupRosterDigest
import com.volnamesh.app.core.nostr.NostrGroupRosterCodec
import com.volnamesh.app.core.nostr.NostrGroupRosterSnapshot
import com.volnamesh.app.core.nostr.NostrGroupRosterMember
import com.volnamesh.app.core.nostr.NostrGroupTextMessage
import com.volnamesh.app.core.nostr.NostrGroupTextMessageCodec
import com.volnamesh.app.core.nostr.NostrGroupMessageCipher
import com.volnamesh.app.core.nostr.NostrGroupMembershipRevocation
import com.volnamesh.app.core.nostr.NostrGroupMembershipRevocationCodec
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
import com.volnamesh.app.data.messenger.MessengerGroupEntity
import com.volnamesh.app.data.messenger.MessengerGroupMemberEntity
import com.volnamesh.app.data.messenger.MessengerGroupInviteEntity
import com.volnamesh.app.data.messenger.MessengerGroupMessageEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import java.security.SecureRandom
import java.util.UUID
import dagger.hilt.android.lifecycle.HiltViewModel

data class NostrChatMessageUi(
    val id: String,
    val peerPubkey: String,
    val text: String,
    val createdAtSeconds: Long,
    val outgoing: Boolean
)

data class NostrGroupChatMessageUi(
    val id: String,
    val senderPubkey: String,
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
    val relayError: String? = null,
    val groups: List<MessengerGroupEntity> = emptyList(),
    val selectedGroupId: String? = null,
    val groupMembers: List<MessengerGroupMemberEntity> = emptyList(),
    val groupMessages: List<NostrGroupChatMessageUi> = emptyList(),
    val groupDraft: String = "",
    val groupTitleInput: String = "",
    val groupMemberInput: String = "",
    val groupError: String? = null,
    val groupInviteStatus: String? = null,
    val pendingGroupInvites: List<MessengerGroupInviteEntity> = emptyList()
)

@HiltViewModel
class NostrChatsViewModel @Inject constructor(
    private val identityStore: NostrIdentityStore,
    private val relayPool: NostrRelayPool,
    private val ingestor: NostrEventIngestor,
    private val sender: NostrNip17Sender,
    private val eventDao: MessengerEventDao,
    private val settings: AppSettingsStore,
    private val profileLookup: NostrPublicProfileLookup,
    private val groupEpochKeyManager: GroupEpochKeyManager
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        NostrChatsUiState(publicKey = identityStore.publicKeyHex())
    )
    val uiState: StateFlow<NostrChatsUiState> = mutableState.asStateFlow()
    private var groupMembersJob: Job? = null
    private var groupMessagesJob: Job? = null
    private val groupIdRandom = SecureRandom()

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
            eventDao.observeGroups().collect { groups ->
                mutableState.value = mutableState.value.copy(groups = groups)
                val selected = mutableState.value.selectedGroupId
                if (selected == null && groups.isNotEmpty()) selectGroup(groups.first().groupId)
                if (selected != null && groups.none { it.groupId == selected }) {
                    groupMembersJob?.cancel()
                    groupMessagesJob?.cancel()
                    mutableState.value = mutableState.value.copy(selectedGroupId = null, groupMembers = emptyList(), groupMessages = emptyList())
                }
            }
        }
        viewModelScope.launch {
            eventDao.observePendingGroupInvites().collect { invites ->
                mutableState.value = mutableState.value.copy(pendingGroupInvites = invites)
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
                val self = identityStore.publicKeyHex()
                val keyBundle = NostrGroupEpochKeyBundleCodec.decode(rumor.content, rumor.pubkey, self)
                if (keyBundle != null) {
                    val existingGroup = eventDao.findGroup(keyBundle.roster.groupId)
                    if (existingGroup != null && keyBundle.roster.revision > existingGroup.membershipRevision) {
                        eventDao.applyGroupRosterSnapshot(
                            groupId = keyBundle.roster.groupId,
                            title = keyBundle.roster.title,
                            creatorPubkey = keyBundle.roster.creatorPubkey,
                            revision = keyBundle.roster.revision,
                            members = keyBundle.roster.members.map {
                                MessengerGroupMemberEntity(keyBundle.roster.groupId, it.pubkey, it.role, rumor.createdAtSeconds * 1000L)
                            },
                            localPubkey = self,
                            nowMillis = System.currentTimeMillis()
                        )
                    }
                    groupEpochKeyManager.importBundle(keyBundle, self)
                } else {
                val revocation = NostrGroupMembershipRevocationCodec.decode(rumor.content, rumor.pubkey, self)
                if (revocation != null) {
                    eventDao.applyGroupMembershipRevocation(
                        groupId = revocation.groupId,
                        creatorPubkey = revocation.creatorPubkey,
                        targetPubkey = revocation.targetPubkey,
                        revision = revocation.membershipRevision,
                        localPubkey = self,
                        nowMillis = System.currentTimeMillis()
                    )
                } else if (NostrGroupMessageCipher.context(rumor.content) != null) {
                    ingestEncryptedGroupMessage(rumor.content, rumor.pubkey, self)
                } else {
                val roster = NostrGroupRosterCodec.decode(rumor.content, rumor.pubkey, self)
                if (roster != null) {
                    eventDao.applyGroupRosterSnapshot(
                        groupId = roster.groupId,
                        title = roster.title,
                        creatorPubkey = roster.creatorPubkey,
                        revision = roster.revision,
                        members = roster.members.map { MessengerGroupMemberEntity(roster.groupId, it.pubkey, it.role, rumor.createdAtSeconds * 1000L) },
                        localPubkey = self,
                        nowMillis = System.currentTimeMillis()
                    )
                } else {
                    val response = NostrGroupInviteResponseCodec.decode(rumor.content, rumor.pubkey, self)
                    if (response != null) {
                        val applied = eventDao.applyGroupInviteResponse(
                            inviteId = response.inviteId,
                            groupId = response.groupId,
                            authenticatedInviteePubkey = response.inviteePubkey,
                            localCreatorPubkey = self,
                            accepted = response.accepted,
                            nowMillis = System.currentTimeMillis()
                        )
                        if (applied && response.accepted) publishGroupRosterSnapshot(response.groupId)
                    } else {
                        val invite = NostrGroupInviteCodec.decode(rumor.content, rumor.pubkey, self)
                        if (invite != null) {
                            eventDao.insertGroupInvite(
                                MessengerGroupInviteEntity(invite.inviteId, invite.groupId, invite.title, invite.creatorPubkey, invite.inviteePubkey, invite.createdAtSeconds, MessengerEventDao.INVITE_PENDING)
                            )
                        } else {
                            eventDao.insertHistory(MessengerHistoryEntity(rumor.id, rumor.pubkey, rumor.createdAtSeconds, false, identityStore.encryptLocalHistory(rumor.content)))
                        }
                    }
                }
                }
                }
                }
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


    /**
     * Rotate the shared epoch key whenever membership changes and deliver a
     * recipient-bound bundle (roster + key) over each member's NIP-17 channel.
     */
    private fun publishGroupRosterSnapshot(groupId: String) {
        viewModelScope.launch {
            val group = eventDao.findGroup(groupId) ?: return@launch
            val self = identityStore.publicKeyHex()
            if (group.creatorPubkey != self || !group.localMembershipActive) return@launch
            val members = eventDao.getGroupMembers(groupId)
            if (members.none { it.pubkey == self && it.role == ROLE_OWNER }) return@launch
            val snapshot = NostrGroupRosterSnapshot(
                groupId = group.groupId,
                title = group.title,
                creatorPubkey = self,
                revision = group.membershipRevision,
                members = members.map { NostrGroupRosterMember(it.pubkey, it.role) }
            )
            val rosterHash = NostrGroupRosterDigest.compute(snapshot)
            val rawKey = groupEpochKeyManager.createOrLoad(group.groupId, group.membershipRevision, rosterHash)
            val keyBase64 = java.util.Base64.getEncoder().encodeToString(rawKey)
            rawKey.fill(0)
            val recipients = members.asSequence().map { it.pubkey }.filter { it != self }.toList()
            val results = recipients.chunked(8).flatMap { batch ->
                coroutineScope {
                    batch.map { recipient ->
                        async {
                            runCatching {
                                val bundle = NostrGroupEpochKeyBundle(
                                    roster = snapshot,
                                    epochKey = NostrGroupEpochKeyEnvelope(
                                        groupId = group.groupId,
                                        creatorPubkey = self,
                                        recipientPubkey = recipient,
                                        epoch = group.membershipRevision,
                                        rosterHash = rosterHash,
                                        keyBase64 = keyBase64,
                                        createdAtSeconds = System.currentTimeMillis() / 1000L
                                    )
                                )
                                sender.sendMessage(recipient, NostrGroupEpochKeyBundleCodec.encode(bundle))
                            }
                        }
                    }.awaitAll()
                }
            }
            val accepted = results.count { it.getOrNull()?.relaysAccepted?.let { count -> count > 0 } == true }
            mutableState.value = mutableState.value.copy(
                groupInviteStatus = when {
                    recipients.isEmpty() -> "Состав группы сохранён. Других участников пока нет."
                    accepted == recipients.size -> "Новый ключ эпохи отправлен всем участникам; relay подтвердили принятие. Доставка на устройства не подтверждена."
                    accepted > 0 -> "Новый ключ эпохи принят relay для $accepted из ${recipients.size} участников. Остальные адресаты не подтверждены."
                    else -> "Новый ключ эпохи сохранён локально, но relay не подтвердили отправку участникам."
                }
            )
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

    fun updateGroupTitle(value: String) {
        mutableState.value = mutableState.value.copy(groupTitleInput = value.take(48), groupError = null)
    }

    fun updateGroupMemberInput(value: String) {
        mutableState.value = mutableState.value.copy(
            groupMemberInput = value.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(64),
            groupError = null
        )
    }

    fun createGroup() {
        val title = mutableState.value.groupTitleInput.trim()
        if (title.isBlank()) {
            mutableState.value = mutableState.value.copy(groupError = "Укажи название группы.")
            return
        }
        viewModelScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val groupId = ByteArray(32).also(groupIdRandom::nextBytes).joinToString("") { "%02x".format(it) }
                val owner = identityStore.publicKeyHex()
                eventDao.createGroupWithMembers(
                    MessengerGroupEntity(groupId, title, owner, now, now),
                    listOf(MessengerGroupMemberEntity(groupId, owner, ROLE_OWNER, now))
                )
                groupId
            }.onSuccess { groupId ->
                mutableState.value = mutableState.value.copy(groupTitleInput = "", groupError = null)
                selectGroup(groupId)
            }.onFailure { error ->
                mutableState.value = mutableState.value.copy(groupError = error.message ?: "Не удалось создать группу.")
            }
        }
    }

    fun selectGroup(groupId: String) {
        if (mutableState.value.groups.none { it.groupId == groupId }) return
        groupMembersJob?.cancel()
        groupMessagesJob?.cancel()
        mutableState.value = mutableState.value.copy(selectedGroupId = groupId, groupMembers = emptyList(), groupMessages = emptyList(), groupError = null)
        groupMembersJob = viewModelScope.launch {
            eventDao.observeGroupMembers(groupId).collect { members ->
                mutableState.value = mutableState.value.copy(groupMembers = members)
            }
        }
        groupMessagesJob = viewModelScope.launch {
            eventDao.observeGroupMessages(groupId).collect { messages ->
                val visible = messages.mapNotNull { message ->
                    runCatching {
                        NostrGroupChatMessageUi(
                            id = message.messageId,
                            senderPubkey = message.senderPubkey,
                            text = identityStore.decryptLocalHistory(message.encryptedText),
                            createdAtSeconds = message.createdAtSeconds,
                            outgoing = message.outgoing
                        )
                    }.getOrNull()
                }
                mutableState.value = mutableState.value.copy(groupMessages = visible)
            }
        }
    }

    fun updateGroupDraft(value: String) {
        mutableState.value = mutableState.value.copy(groupDraft = value.take(16_384), groupError = null)
    }

    private suspend fun ingestEncryptedGroupMessage(
        payload: String,
        authenticatedSenderPubkey: String,
        localPubkey: String
    ) {
        val context = NostrGroupMessageCipher.context(payload) ?: return
        val group = eventDao.findGroup(context.groupId) ?: return
        if (!group.localMembershipActive || group.membershipRevision != context.epoch) return
        val members = eventDao.getGroupMembers(context.groupId)
        if (members.none { it.pubkey == localPubkey }) return
        val roster = NostrGroupRosterSnapshot(
            groupId = group.groupId,
            title = group.title,
            creatorPubkey = group.creatorPubkey,
            revision = group.membershipRevision,
            members = members.map { NostrGroupRosterMember(it.pubkey, it.role) }
        )
        val rosterHash = runCatching { NostrGroupRosterDigest.compute(roster) }.getOrNull() ?: return
        if (rosterHash != context.rosterHash) return
        val epochKey = runCatching {
            groupEpochKeyManager.load(context.groupId, context.epoch, rosterHash)
        }.getOrNull() ?: return
        val plaintext = try {
            runCatching {
                NostrGroupMessageCipher.decrypt(
                    payload = payload,
                    key = epochKey,
                    expectedGroupId = context.groupId,
                    expectedEpoch = context.epoch,
                    expectedRosterHash = rosterHash
                )
            }.getOrNull()
        } finally {
            epochKey.fill(0)
        } ?: return
        val message = NostrGroupTextMessageCodec.decode(plaintext, authenticatedSenderPubkey) ?: return
        if (message.groupId != context.groupId || message.membershipRevision != context.epoch) return
        eventDao.insertIncomingGroupMessageIfCurrent(
            MessengerGroupMessageEntity(
                message.messageId,
                message.groupId,
                message.senderPubkey,
                message.createdAtSeconds,
                false,
                identityStore.encryptLocalHistory(message.text)
            ),
            message.membershipRevision
        )
    }

    fun sendGroupMessage() {
        val current = mutableState.value
        val groupId = current.selectedGroupId ?: return
        val text = current.groupDraft.trim()
        if (text.isBlank() || current.sending) return
        val self = identityStore.publicKeyHex()
        mutableState.value = current.copy(sending = true, groupError = null, groupInviteStatus = null)
        viewModelScope.launch {
            try {
                val group = eventDao.findGroup(groupId) ?: error("Группа больше не существует.")
                val members = eventDao.getGroupMembers(groupId)
                require(group.localMembershipActive) { "Членство в этой группе отозвано." }
                require(members.any { it.pubkey == self }) { "Ты больше не состоишь в этой группе." }
                val messageId = UUID.randomUUID().toString()
                val now = System.currentTimeMillis() / 1000L
                val envelope = NostrGroupTextMessage(messageId, groupId, self, group.membershipRevision, now, text)
                val roster = NostrGroupRosterSnapshot(
                    groupId = group.groupId,
                    title = group.title,
                    creatorPubkey = group.creatorPubkey,
                    revision = group.membershipRevision,
                    members = members.map { NostrGroupRosterMember(it.pubkey, it.role) }
                )
                val rosterHash = NostrGroupRosterDigest.compute(roster)
                val epochKey = groupEpochKeyManager.load(groupId, group.membershipRevision, rosterHash)
                    ?: if (members.size == 1 && group.creatorPubkey == self) {
                        groupEpochKeyManager.createOrLoad(groupId, group.membershipRevision, rosterHash)
                    } else {
                        error("Ключ текущей эпохи группы ещё не получен. Дождитесь синхронизации ключа и повторите отправку.")
                    }
                val payload = try {
                    NostrGroupMessageCipher.encrypt(
                        plaintext = NostrGroupTextMessageCodec.encode(envelope),
                        key = epochKey,
                        groupId = groupId,
                        epoch = group.membershipRevision,
                        rosterHash = rosterHash
                    )
                } finally {
                    epochKey.fill(0)
                }
                val local = MessengerGroupMessageEntity(messageId, groupId, self, now, true, identityStore.encryptLocalHistory(text))
                require(eventDao.insertGroupMessage(local) != -1L) { "Не удалось сохранить сообщение локально." }
                val recipients = members.map { it.pubkey }.filter { it != self }
                val results = recipients.chunked(8).flatMap { batch ->
                    coroutineScope {
                        batch.map { recipient ->
                            async { runCatching { sender.sendMessage(recipient, payload) } }
                        }.awaitAll()
                    }
                }
                val accepted = results.count { it.getOrNull()?.relaysAccepted?.let { count -> count > 0 } == true }
                mutableState.value = mutableState.value.copy(
                    groupDraft = "",
                    groupInviteStatus = when {
                        recipients.isEmpty() -> "Сообщение сохранено локально: в группе пока только ты."
                        accepted == recipients.size -> "Relay подтвердили отправку всем ${recipients.size} участникам. Это не подтверждает доставку или прочтение."
                        accepted > 0 -> "Relay подтвердили отправку $accepted из ${recipients.size} адресатов. Остальные сообщения остаются в очереди/ожидают повтора."
                        else -> "Сообщение сохранено локально; подтверждение relay не получено. Доставка участникам не подтверждена."
                    }
                )
            } catch (error: Exception) {
                mutableState.value = mutableState.value.copy(groupError = error.message ?: "Не удалось отправить групповое сообщение.")
            } finally {
                mutableState.value = mutableState.value.copy(sending = false)
            }
        }
    }

    fun sendGroupInvite() {
        val current = mutableState.value
        val groupId = current.selectedGroupId ?: return
        val pubkey = current.groupMemberInput.lowercase()
        if (!pubkey.matches(Regex("[0-9a-f]{64}"))) {
            mutableState.value = current.copy(groupError = "Нужен публичный ключ участника из 64 hex-символов.")
            return
        }
        val publicKeyBytes = pubkey.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        if (!NostrSchnorr.isValidPublicKey(publicKeyBytes)) {
            mutableState.value = current.copy(groupError = "Этот ключ не является допустимым публичным ключом secp256k1.")
            return
        }
        viewModelScope.launch {
            runCatching {
                val group = eventDao.findGroup(groupId) ?: error("Группа больше не существует.")
                val self = identityStore.publicKeyHex()
                require(group.creatorPubkey == self) { "Только создатель может приглашать участников." }
                require(pubkey != self) { "Нельзя пригласить собственную учётную запись." }
                val currentMembers = eventDao.getGroupMembers(groupId)
                require(currentMembers.none { it.pubkey == pubkey }) {
                    "Этот участник уже находится в локальном составе группы."
                }
                require(currentMembers.size < MAX_GROUP_MEMBERS) {
                    "В группе уже достигнут лимит в $MAX_GROUP_MEMBERS участников."
                }
                val invite = NostrGroupInvite(
                    inviteId = UUID.randomUUID().toString(),
                    groupId = group.groupId,
                    title = group.title,
                    creatorPubkey = self,
                    inviteePubkey = pubkey,
                    createdAtSeconds = System.currentTimeMillis() / 1000L
                )
                val payload = NostrGroupInviteCodec.encode(invite)
                val inserted = eventDao.insertGroupInvite(
                    MessengerGroupInviteEntity(invite.inviteId, invite.groupId, invite.title, self, pubkey, invite.createdAtSeconds, MessengerEventDao.INVITE_SENT)
                )
                require(inserted > 0L) { "Не удалось сохранить приглашение локально." }
                sender.sendMessage(pubkey, payload)
            }.onSuccess { result ->
                mutableState.value = mutableState.value.copy(
                    groupMemberInput = "",
                    groupError = null,
                    groupInviteStatus = if (result.relaysAccepted > 0) {
                        "Зашифрованное приглашение принято relay. Участник ещё не подтвердил вступление."
                    } else {
                        "Приглашение сохранено в исходящей очереди; подтверждения relay пока нет. Участник ещё не вступил."
                    }
                )
            }.onFailure { error ->
                mutableState.value = mutableState.value.copy(
                    groupError = error.message ?: "Не удалось отправить приглашение.",
                    groupInviteStatus = null
                )
            }
        }
    }

    fun acceptGroupInvite(inviteId: String) {
        viewModelScope.launch {
            runCatching {
                val invite = eventDao.findGroupInvite(inviteId) ?: error("Приглашение больше не существует.")
                require(invite.status == MessengerEventDao.INVITE_PENDING) { "Приглашение уже обработано." }
                val self = identityStore.publicKeyHex()
                require(invite.inviteePubkey == self) { "Приглашение адресовано другому ключу." }
                val now = System.currentTimeMillis()
                val group = MessengerGroupEntity(invite.groupId, invite.title, invite.creatorPubkey, invite.createdAtSeconds * 1000L, now)
                val roster = listOf(
                    MessengerGroupMemberEntity(invite.groupId, invite.creatorPubkey, ROLE_OWNER, now),
                    MessengerGroupMemberEntity(invite.groupId, self, ROLE_MEMBER, now)
                )
                require(eventDao.acceptGroupInvite(inviteId, group, roster)) { "Не удалось принять приглашение: группа уже существует или приглашение недействительно." }
                val response = NostrGroupInviteResponse(
                    inviteId = invite.inviteId,
                    groupId = invite.groupId,
                    creatorPubkey = invite.creatorPubkey,
                    inviteePubkey = self,
                    accepted = true,
                    respondedAtSeconds = System.currentTimeMillis() / 1000L
                )
                runCatching {
                    sender.sendMessage(invite.creatorPubkey, NostrGroupInviteResponseCodec.encode(response))
                }.onSuccess { result ->
                    mutableState.value = mutableState.value.copy(
                        groupInviteStatus = if (result.relaysAccepted > 0) {
                            "Группа создана локально; подтверждение вступления принято relay."
                        } else {
                            "Группа создана локально; подтверждение сохранено в очереди, но relay ещё не подтвердил его."
                        }
                    )
                }.onFailure {
                    mutableState.value = mutableState.value.copy(
                        groupInviteStatus = "Группа создана локально, но отправка подтверждения не удалась. Попробуй позже."
                    )
                }
            }.onFailure { error ->
                mutableState.value = mutableState.value.copy(groupError = error.message ?: "Не удалось принять приглашение.")
            }
        }
    }

    fun rejectGroupInvite(inviteId: String) {
        viewModelScope.launch {
            val invite = eventDao.findGroupInvite(inviteId) ?: return@launch
            if (invite.status == MessengerEventDao.INVITE_PENDING &&
                eventDao.updateGroupInviteStatus(inviteId, MessengerEventDao.INVITE_REJECTED) == 1
            ) {
                val response = NostrGroupInviteResponse(
                    inviteId = invite.inviteId,
                    groupId = invite.groupId,
                    creatorPubkey = invite.creatorPubkey,
                    inviteePubkey = identityStore.publicKeyHex(),
                    accepted = false,
                    respondedAtSeconds = System.currentTimeMillis() / 1000L
                )
                runCatching { sender.sendMessage(invite.creatorPubkey, NostrGroupInviteResponseCodec.encode(response)) }
            }
        }
    }
    fun removeGroupMember(pubkey: String) {
        val groupId = mutableState.value.selectedGroupId ?: return
        viewModelScope.launch {
            runCatching {
                val group = eventDao.findGroup(groupId) ?: error("Группа больше не существует.")
                require(group.creatorPubkey == identityStore.publicKeyHex()) { "Управлять составом может только создатель группы на этом устройстве." }
                val nowMillis = System.currentTimeMillis()
                val nextRevision = eventDao.removeGroupMemberAndAdvanceRevision(
                    groupId = groupId,
                    pubkey = pubkey,
                    localCreatorPubkey = group.creatorPubkey,
                    nowMillis = nowMillis
                ) ?: error("Создателя нельзя удалить; участник мог уже покинуть группу.")
                val revocationPayload = NostrGroupMembershipRevocationCodec.encode(
                    NostrGroupMembershipRevocation(
                        groupId = groupId,
                        creatorPubkey = group.creatorPubkey,
                        targetPubkey = pubkey,
                        membershipRevision = nextRevision,
                        revokedAtSeconds = System.currentTimeMillis() / 1000L
                    )
                )
                val revocationResult = runCatching { sender.sendMessage(pubkey, revocationPayload) }
                if (revocationResult.isFailure || revocationResult.getOrNull()?.relaysAccepted == 0) {
                    mutableState.value = mutableState.value.copy(
                        groupInviteStatus = "Участник удалён локально, но relay не подтвердили отправку отзыва. Его устройство может ещё не знать об удалении."
                    )
                }
                publishGroupRosterSnapshot(groupId)
            }.onFailure { error ->
                mutableState.value = mutableState.value.copy(groupError = error.message ?: "Не удалось удалить участника.")
            }
        }
    }

    private companion object {
        const val ROLE_OWNER = "OWNER"
        const val ROLE_MEMBER = "MEMBER"
        const val MAX_GROUP_MEMBERS = 100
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
