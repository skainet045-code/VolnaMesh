package com.volnamesh.app.ui.screens.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volnamesh.app.core.nostr.NostrConnectionStatus
import com.volnamesh.app.ui.theme.VolnaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NostrChatsScreen(
    viewModel: NostrChatsViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var relaySettingsExpanded by remember { mutableStateOf(false) }
    val qrScanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(viewModel::lookupScannedProfile)
    }
    val visibleMessages = state.messages.filter {
        state.recipientPublicKey.length != 64 || it.peerPubkey.equals(state.recipientPublicKey, ignoreCase = true)
    }
    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = VolnaColors.SurfaceCard
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("INTERNET MESSENGER • NOSTR", style = MaterialTheme.typography.labelMedium, color = VolnaColors.CyberCyan)
                Text(
                    if (state.relayStatus == NostrConnectionStatus.CONNECTED) "В сети" else "Соединение…",
                    style = MaterialTheme.typography.titleMedium
                )
                Text("Твой публичный ключ", style = MaterialTheme.typography.labelSmall, color = VolnaColors.TextSecondary)
                Text(state.publicKey, style = MaterialTheme.typography.bodySmall)
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = VolnaColors.SurfaceCard
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { relaySettingsExpanded = !relaySettingsExpanded }) {
                    Text(if (relaySettingsExpanded) "Скрыть relay (${state.relayConnections.size})" else "Настройки relay (${state.relayConnections.count { it.connected }} онлайн)")
                }
                if (relaySettingsExpanded) {
                    state.relayConnections.forEach { relay ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(relay.url, style = MaterialTheme.typography.bodySmall)
                                Text(if (relay.connected) "Подключён · " + (relay.handshakeLatencyMillis?.toString() ?: "—") + " мс" else "Нет соединения", style = MaterialTheme.typography.labelSmall, color = if (relay.connected) VolnaColors.CyberCyan else VolnaColors.TextSecondary)
                            }
                            TextButton(onClick = { viewModel.removeRelay(relay.url) }) { Text("Удалить") }
                        }
                    }
                    OutlinedTextField(value = state.relayInput, onValueChange = viewModel::updateRelayInput, modifier = Modifier.fillMaxWidth(), label = { Text("Добавить relay (wss://…)") }, singleLine = true)
                    Button(onClick = viewModel::addRelay, enabled = state.relayInput.isNotBlank()) { Text("Добавить") }
                    state.relayError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Text("Пустой список отключает подключения Nostr. Mesh-радио эти адреса не использует.", style = MaterialTheme.typography.labelSmall, color = VolnaColors.TextSecondary)
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = VolnaColors.SurfaceCard
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Контакты Nostr", style = MaterialTheme.typography.labelMedium, color = VolnaColors.CyberCyan)
                OutlinedTextField(
                    value = state.profileLookupInput,
                    onValueChange = viewModel::updateProfileLookupInput,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Найти по npub или публичному ключу") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val options = ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("Наведите камеру на QR-код VolnaMesh")
                                .setBeepEnabled(false)
                                .setOrientationLocked(false)
                            qrScanner.launch(options)
                        }
                    ) {
                        Text("Сканировать QR")
                    }
                    Button(
                        onClick = viewModel::lookupPublicProfile,
                        enabled = state.profileLookupInput.isNotBlank() && !state.profileLookupLoading
                    ) {
                        if (state.profileLookupLoading) {
                            CircularProgressIndicator()
                        } else {
                            Text("Найти профиль")
                        }
                    }
                }
                state.profileLookupError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                state.profileLookup?.let { profile ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = VolnaColors.SurfaceElevated
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(profile.nickname, style = MaterialTheme.typography.titleMedium)
                            if (profile.about.isNotBlank()) {
                                Text(profile.about, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(profile.npub, style = MaterialTheme.typography.labelSmall, color = VolnaColors.TextSecondary)
                            Button(onClick = viewModel::addLookedUpProfile) {
                                Text("Сохранить контакт и открыть чат")
                            }
                        }
                    }
                }
                if (state.contacts.isEmpty()) {
                    Text("Адресная книга пока пуста. Контакты синхронизируются из твоего списка NIP-02.", style = MaterialTheme.typography.bodySmall, color = VolnaColors.TextSecondary)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.contacts.forEach { contact ->
                            val selected = state.recipientPublicKey.equals(contact.pubkey, ignoreCase = true)
                            Surface(
                                modifier = Modifier.clickable { viewModel.selectContact(contact.pubkey) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) VolnaColors.CyberCyan.copy(alpha = 0.18f) else VolnaColors.SurfaceElevated
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(contact.petname?.takeIf { it.isNotBlank() } ?: contact.pubkey.take(10) + "…", style = MaterialTheme.typography.labelMedium, color = if (selected) VolnaColors.CyberCyan else VolnaColors.TextPrimary)
                                    Text(contact.pubkey.take(8) + "…", style = MaterialTheme.typography.labelSmall, color = VolnaColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (state.pendingGroupInvites.isNotEmpty()) {
            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = VolnaColors.SurfaceCard) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Входящие приглашения", style = MaterialTheme.typography.labelMedium, color = VolnaColors.CyberCyan)
                    state.pendingGroupInvites.forEach { invite ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(invite.title, style = MaterialTheme.typography.titleSmall)
                            Text("Создатель: ${invite.creatorPubkey.take(16)}…", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { viewModel.acceptGroupInvite(invite.inviteId) }) { Text("Принять") }
                                TextButton(onClick = { viewModel.rejectGroupInvite(invite.inviteId) }) { Text("Отклонить") }
                            }
                        }
                    }
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = VolnaColors.SurfaceCard
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Группы", style = MaterialTheme.typography.labelMedium, color = VolnaColors.CyberCyan)
                OutlinedTextField(
                    value = state.groupTitleInput,
                    onValueChange = viewModel::updateGroupTitle,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Название новой группы") },
                    singleLine = true
                )
                Button(onClick = viewModel::createGroup, enabled = state.groupTitleInput.isNotBlank()) { Text("Создать группу") }
                if (state.groups.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.groups.forEach { group ->
                            val selected = state.selectedGroupId == group.groupId
                            Surface(
                                modifier = Modifier.clickable { viewModel.selectGroup(group.groupId) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) VolnaColors.CyberCyan.copy(alpha = 0.18f) else VolnaColors.SurfaceElevated
                            ) {
                                Text(group.title, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp), color = if (selected) VolnaColors.CyberCyan else VolnaColors.TextPrimary)
                            }
                        }
                    }
                } else {
                    Text("Пока нет групп. Создай первую группу.", style = MaterialTheme.typography.bodySmall, color = VolnaColors.TextSecondary)
                }
                val selectedGroup = state.groups.firstOrNull { it.groupId == state.selectedGroupId }
                if (selectedGroup != null) {
                    Text("Участники · " + selectedGroup.title + " · " + state.groupMembers.size + " · версия состава " + selectedGroup.membershipRevision, style = MaterialTheme.typography.labelMedium)
                    if (!selectedGroup.localMembershipActive) {
                        Text("Твоё членство отозвано создателем. Новые сообщения этой группы заблокированы.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    state.groupMembers.forEach { member ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(member.pubkey.take(16) + "… · " + member.role, style = MaterialTheme.typography.bodySmall)
                            if (selectedGroup.localMembershipActive && selectedGroup.creatorPubkey == state.publicKey && member.pubkey != selectedGroup.creatorPubkey) {
                                TextButton(onClick = { viewModel.removeGroupMember(member.pubkey) }) { Text("Удалить") }
                            }
                        }
                    }
                    Text("Сообщения группы", style = MaterialTheme.typography.labelMedium, color = VolnaColors.CyberCyan)
                    if (state.groupMessages.isEmpty()) {
                        Text("Пока нет групповых сообщений.", style = MaterialTheme.typography.bodySmall, color = VolnaColors.TextSecondary)
                    } else {
                        state.groupMessages.takeLast(8).forEach { message ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(
                                    (if (message.outgoing) "Ты" else message.senderPubkey.take(12) + "…") + " · " +
                                        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.createdAtSeconds * 1000L)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VolnaColors.CyberCyan
                                )
                                Text(message.text, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = state.groupDraft,
                        onValueChange = viewModel::updateGroupDraft,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Сообщение в группу") },
                        maxLines = 3
                    )
                    Button(
                        onClick = viewModel::sendGroupMessage,
                        enabled = selectedGroup.localMembershipActive && !state.sending && state.groupDraft.isNotBlank() && state.groupMembers.any { it.pubkey == state.publicKey }
                    ) { Text("Отправить в группу") }
                    OutlinedTextField(
                        value = state.groupMemberInput,
                        onValueChange = viewModel::updateGroupMemberInput,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Публичный ключ участника (hex)") },
                        singleLine = true
                    )
                    Button(onClick = viewModel::sendGroupInvite, enabled = selectedGroup.localMembershipActive && selectedGroup.creatorPubkey == state.publicKey && state.groupMemberInput.length == 64) { Text("Отправить приглашение") }
                }
                state.groupInviteStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VolnaColors.TextSecondary) }
                state.groupError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Text("Групповой текст передаётся отдельными зашифрованными NIP-17 сообщениями каждому участнику. Это не общий групповой ключ: смена ключей, подтверждения доставки/прочтения и синхронизация истории ещё не реализованы.", style = MaterialTheme.typography.labelSmall, color = VolnaColors.TextSecondary)
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = VolnaColors.SurfaceCard
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Очередь исходящих: ${state.pendingOutboxCount} ожидают подтверждения · ${state.relayAcceptedOutboxCount} приняты релеями",
                    style = MaterialTheme.typography.labelSmall,
                    color = VolnaColors.TextSecondary
                )
                Text(
                    "Принятие релеем не означает доставку или прочтение собеседником.",
                    style = MaterialTheme.typography.labelSmall,
                    color = VolnaColors.TextSecondary
                )
            }
        }
        OutlinedTextField(
            value = state.recipientPublicKey,
            onValueChange = viewModel::updateRecipient,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Публичный ключ собеседника (hex)") },
            supportingText = { Text("Выбери контакт или введи 64 hex-символа вручную. Это отдельный интернет-чат, не Mesh-канал.") },
            singleLine = true
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.recipientPublicKey.length == 64) {
                item {
                    TextButton(onClick = viewModel::clearSelectedConversation) {
                        Text("← Все чаты")
                    }
                }
                if (visibleMessages.isEmpty()) {
                    item {
                        Text(
                            "В этой переписке пока нет сообщений.",
                            color = VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                items(visibleMessages, key = { it.id }) { message ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(0.88f),
                            shape = RoundedCornerShape(16.dp),
                            color = if (message.outgoing) VolnaColors.CyberCyan.copy(alpha = 0.12f) else VolnaColors.SurfaceCard
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    if (message.outgoing) "ТЫ" else message.peerPubkey.take(12) + "…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VolnaColors.CyberCyan
                                )
                                Text(message.text, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(message.createdAtSeconds * 1000L)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VolnaColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            } else {
                if (state.conversations.isEmpty()) {
                    item {
                        Text(
                            "Пока нет переписок. Выбери контакт или введи публичный ключ, чтобы начать новый чат.",
                            color = VolnaColors.TextSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                items(state.conversations, key = { it.peerPubkey }) { conversation ->
                    val contact = state.contacts.firstOrNull {
                        it.pubkey.equals(conversation.peerPubkey, ignoreCase = true)
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            viewModel.selectContact(conversation.peerPubkey)
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = VolnaColors.SurfaceCard
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    contact?.petname?.takeIf { it.isNotBlank() }
                                        ?: conversation.peerPubkey.take(16) + "…",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = VolnaColors.TextPrimary
                                )
                                Text(
                                    (if (conversation.latestMessage.outgoing) "Вы: " else "") +
                                        conversation.latestMessage.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VolnaColors.TextSecondary,
                                    maxLines = 2
                                )
                                Text(
                                    conversation.peerPubkey,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VolnaColors.TextSecondary,
                                    maxLines = 1
                                )
                            }
                            Column {
                                Text(
                                    SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(
                                        Date(conversation.latestMessage.createdAtSeconds * 1000L)
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VolnaColors.TextSecondary
                                )
                                Text(
                                    "${conversation.messageCount} сообщ.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VolnaColors.CyberCyan
                                )
                            }
                        }
                    }
                }
            }
        }
        state.deliveryInfo?.let { Text(it, color = VolnaColors.TextSecondary, style = MaterialTheme.typography.labelSmall) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = viewModel::updateDraft,
                modifier = Modifier.weight(1f),
                label = { Text("Сообщение") },
                maxLines = 4
            )
            Button(
                onClick = viewModel::send,
                enabled = !state.sending && state.draft.isNotBlank() && state.recipientPublicKey.length == 64
            ) {
                if (state.sending) CircularProgressIndicator() else Text("➤")
            }
        }
    }
}
