package com.volnamesh.app.ui.screens.chat

/**
 * Inbox row derived from locally encrypted message history after in-memory decryption.
 * The preview text is UI state only and is never persisted as plaintext.
 */
data class NostrConversationPreview(
    val peerPubkey: String,
    val latestMessage: NostrChatMessageUi,
    val messageCount: Int
)

internal object NostrConversationPreviewMapper {
    fun map(messages: List<NostrChatMessageUi>): List<NostrConversationPreview> =
        messages
            .groupBy { it.peerPubkey.lowercase() }
            .mapNotNull { (peerPubkey, peerMessages) ->
                val latest = peerMessages.maxWithOrNull(
                    compareBy<NostrChatMessageUi> { it.createdAtSeconds }.thenBy { it.id }
                ) ?: return@mapNotNull null
                NostrConversationPreview(
                    peerPubkey = peerPubkey,
                    latestMessage = latest,
                    messageCount = peerMessages.size
                )
            }
            .sortedWith(
                compareByDescending<NostrConversationPreview> { it.latestMessage.createdAtSeconds }
                    .thenBy { it.peerPubkey }
            )
}
