package com.volnamesh.app.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class NostrConversationPreviewMapperTest {
    @Test
    fun groupsMessagesByPeerAndUsesLatestMessage() {
        val result = NostrConversationPreviewMapper.map(
            listOf(
                message("a1", "a".repeat(64), 10, false, "first"),
                message("b1", "b".repeat(64), 12, true, "other peer"),
                message("a2", "A".repeat(64), 15, true, "latest")
            )
        )

        assertEquals(2, result.size)
        assertEquals("a".repeat(64), result[0].peerPubkey)
        assertEquals("a2", result[0].latestMessage.id)
        assertEquals("latest", result[0].latestMessage.text)
        assertEquals(2, result[0].messageCount)
        assertEquals("b".repeat(64), result[1].peerPubkey)
        assertEquals(1, result[1].messageCount)
    }

    @Test
    fun sortsConversationsByLatestActivityDescending() {
        val result = NostrConversationPreviewMapper.map(
            listOf(
                message("older", "a".repeat(64), 5, false),
                message("newer", "b".repeat(64), 20, false),
                message("middle", "c".repeat(64), 10, true)
            )
        )

        assertEquals(
            listOf("b".repeat(64), "c".repeat(64), "a".repeat(64)),
            result.map { it.peerPubkey }
        )
    }

    @Test
    fun emptyHistoryProducesEmptyInbox() {
        assertEquals(emptyList<NostrConversationPreview>(), NostrConversationPreviewMapper.map(emptyList()))
    }

    private fun message(
        id: String,
        peer: String,
        timestamp: Long,
        outgoing: Boolean,
        text: String = "message"
    ) = NostrChatMessageUi(id, peer, text, timestamp, outgoing)
}
