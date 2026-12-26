package com.volnamesh.app.data.chat

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.UUID

class RoomVoiceNotePacketStoreTest {
    @Test
    fun persistsEncryptedPacketUnderCanonicalSessionKey() = kotlinx.coroutines.runBlocking {
        val dao = RecordingChatMessageDao()
        val store = RoomVoiceNotePacketStore(dao)
        val packet = MeshPacket(
            packetId = UUID.fromString("123e4567-e89b-12d3-a456-426614174000"),
            senderId = "0123456789abcdef",
            channelId = 7,
            payloadType = MeshPayloadType.VOICE_NOTE,
            timestampEpochMillis = 1_700_000_000_000L,
            nonce = ByteArray(MeshPacket.NONCE_BYTES) { it.toByte() },
            encryptedPayload = byteArrayOf(9, 8, 7, 6)
        )

        store.persist(packet, 42L)

        val saved = requireNotNull(dao.inserted)
        assertEquals("voice-note:7:0123456789abcdef:42", saved.conversationId)
        assertEquals(packet.packetId.toString(), saved.packetId)
        assertEquals(MeshPayloadType.VOICE_NOTE.wireValue, saved.payloadType)
        assertEquals("voice-note", saved.routeLabel)
        val restored = MeshPacketCodec.decode(saved.encodedPacket)
        assertEquals(packet.packetId, restored.packetId)
        assertEquals(packet.senderId, restored.senderId)
        assertEquals(packet.channelId, restored.channelId)
        assertEquals(packet.payloadType, restored.payloadType)
        assertArrayEquals(packet.nonce, restored.nonce)
        assertArrayEquals(packet.encryptedPayload, restored.encryptedPayload)
    }

    @Test
    fun rejectsNonVoicePacketWithoutWritingToRoom() {
        val dao = RecordingChatMessageDao()
        val store = RoomVoiceNotePacketStore(dao)
        val packet = MeshPacket(
            senderId = "0123456789abcdef",
            channelId = 1,
            payloadType = MeshPayloadType.TEXT,
            nonce = ByteArray(MeshPacket.NONCE_BYTES),
            encryptedPayload = byteArrayOf(1)
        )

        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { store.persist(packet, 1L) }
        }
        assertEquals(null, dao.inserted)
    }

    private class RecordingChatMessageDao : ChatMessageDao {
        var inserted: ChatMessageEntity? = null

        override suspend fun insert(message: ChatMessageEntity): Long {
            inserted = message
            return 1L
        }

        override fun observeChannel(channelId: Int): Flow<List<ChatMessageEntity>> = emptyFlow()
        override fun observeConversation(conversationId: String): Flow<List<ChatMessageEntity>> = emptyFlow()
        override fun observeConversationIds(): Flow<List<String>> = emptyFlow()
        override fun observeVoiceNoteSessionKeys(channelId: Int): Flow<List<String>> = emptyFlow()
        override suspend fun getVoiceNotePackets(sessionKey: String): List<ChatMessageEntity> = emptyList()
        override suspend fun hasVoiceNoteAbortTombstone(sessionKey: String): Boolean = false
        override suspend fun deleteVoiceNotePackets(sessionKey: String): Int = 0
        override suspend fun deleteOlderThan(olderThan: Long): Int = 0
    }
}
