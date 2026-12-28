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
        assertEquals("voice-note-pending", saved.routeLabel)
        val restored = MeshPacketCodec.decode(saved.encodedPacket)
        assertEquals(packet.packetId, restored.packetId)
        assertEquals(packet.senderId, restored.senderId)
        assertEquals(packet.channelId, restored.channelId)
        assertEquals(packet.payloadType, restored.payloadType)
        assertArrayEquals(packet.nonce, restored.nonce)
        assertArrayEquals(packet.encryptedPayload, restored.encryptedPayload)
        assertEquals(1, store.pendingPackets().size)
        store.markTransportAccepted(packet.packetId)
        assertEquals(0, store.pendingPackets().size)
    }

    @Test
    fun quarantinesMalformedRowWithoutBlockingLaterPendingPackets() = kotlinx.coroutines.runBlocking {
        val dao = RecordingChatMessageDao()
        val store = RoomVoiceNotePacketStore(dao)
        val validPacket = MeshPacket(
            packetId = UUID.fromString("123e4567-e89b-12d3-a456-426614174001"),
            senderId = "0123456789abcdef",
            channelId = 7,
            payloadType = MeshPayloadType.VOICE_NOTE,
            timestampEpochMillis = 1_700_000_000_001L,
            nonce = ByteArray(MeshPacket.NONCE_BYTES),
            encryptedPayload = byteArrayOf(4, 5, 6)
        )
        dao.addPendingRow(
            ChatMessageEntity(
                packetId = "123e4567-e89b-12d3-a456-426614174002",
                channelId = 7,
                senderId = validPacket.senderId,
                recipientId = validPacket.recipientId,
                conversationId = "voice-note:7:${validPacket.senderId}:43",
                payloadType = MeshPayloadType.VOICE_NOTE.wireValue,
                timestampEpochMillis = validPacket.timestampEpochMillis - 1,
                encodedPacket = byteArrayOf(0, 1, 2),
                routeLabel = "voice-note-pending"
            )
        )
        dao.addPendingRow(
            ChatMessageEntity(
                packetId = validPacket.packetId.toString(),
                channelId = validPacket.channelId,
                senderId = validPacket.senderId,
                recipientId = validPacket.recipientId,
                conversationId = "voice-note:7:${validPacket.senderId}:43",
                payloadType = MeshPayloadType.VOICE_NOTE.wireValue,
                timestampEpochMillis = validPacket.timestampEpochMillis,
                encodedPacket = MeshPacketCodec.encode(validPacket),
                routeLabel = "voice-note-pending"
            )
        )

        val pending = store.pendingPackets()

        assertEquals(listOf(validPacket.packetId), pending.map { it.packetId })
        assertEquals(
            "voice-note-corrupt",
            dao.row("123e4567-e89b-12d3-a456-426614174002")?.routeLabel
        )
        assertEquals("voice-note-pending", dao.row(validPacket.packetId.toString())?.routeLabel)
    }

    @Test
    fun incomingPacketReceiptIsIdempotentAndProcessedRowsStayOutOfPendingQueue() =
        kotlinx.coroutines.runBlocking {
            val dao = RecordingChatMessageDao()
            val row = IncomingPacketEntity(
                packetId = "123e4567-e89b-12d3-a456-426614174099",
                ingress = "BLE",
                receivedAtEpochMillis = 1_700_000_000_000L,
                payloadType = MeshPayloadType.VOICE_NOTE.wireValue,
                encodedPacket = byteArrayOf(1, 2, 3)
            )

            assertEquals(1L, dao.insertIncomingPacket(row))
            assertEquals(-1L, dao.insertIncomingPacket(row))
            assertEquals(listOf(row), dao.getPendingIncomingPackets(10))

            assertEquals(1, dao.markIncomingPacketProcessed(row.packetId))
            assertEquals(0, dao.getPendingIncomingPackets(10).size)
            assertEquals(-1L, dao.insertIncomingPacket(row))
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
        private val rows = mutableListOf<ChatMessageEntity>()
        private val incomingRows = linkedMapOf<String, IncomingPacketEntity>()

        fun addPendingRow(row: ChatMessageEntity) {
            rows += row
        }

        fun row(packetId: String): ChatMessageEntity? = rows.firstOrNull { it.packetId == packetId }

        override suspend fun insert(message: ChatMessageEntity): Long {
            inserted = message
            rows += message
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
        override suspend fun insertIncomingPacket(packet: IncomingPacketEntity): Long {
            if (incomingRows.containsKey(packet.packetId)) return -1L
            incomingRows[packet.packetId] = packet
            return 1L
        }
        override suspend fun getIncomingPacket(packetId: String): IncomingPacketEntity? =
            incomingRows[packetId]

        override fun observeIncomingPackets(): Flow<List<IncomingPacketEntity>> = emptyFlow()
        override suspend fun getPendingIncomingPackets(limit: Int): List<IncomingPacketEntity> =
            incomingRows.values.filter { !it.processed }.take(limit)

        override suspend fun getPendingIncomingSosPackets(limit: Int): List<IncomingPacketEntity> =
            incomingRows.values.filter {
                !it.processed && it.payloadType in setOf(4, 10, 11)
            }.take(limit)
        override suspend fun markIncomingPacketProcessed(packetId: String): Int {
            val row = incomingRows[packetId] ?: return 0
            if (row.processed) return 0
            incomingRows[packetId] = row.copy(processed = true)
            return 1
        }
        override suspend fun deleteOldIncomingPackets(olderThan: Long): Int {
            val expired = incomingRows.values.filter { it.processed && it.receivedAtEpochMillis < olderThan }
            expired.forEach { incomingRows.remove(it.packetId) }
            return expired.size
        }

        override suspend fun getPendingVoiceNotePackets(limit: Int): List<ChatMessageEntity> =
            rows.filter { it.routeLabel == "voice-note-pending" }
                .sortedWith(compareBy<ChatMessageEntity> { it.timestampEpochMillis }.thenBy { it.id })
                .take(limit)

        override suspend fun getPendingOutgoingPackets(limit: Int): List<ChatMessageEntity> =
            rows.filter { it.routeLabel == "outgoing-pending" && it.payloadType in listOf(1, 11) }
                .sortedWith(compareBy<ChatMessageEntity> { it.timestampEpochMillis }.thenBy { it.id })
                .take(limit)

        override suspend fun markOutgoingPacketAccepted(packetId: String): Int {
            val index = rows.indexOfFirst { it.packetId == packetId && it.routeLabel == "outgoing-pending" }
            if (index < 0) return 0
            rows[index] = rows[index].copy(
                routeLabel = if (rows[index].payloadType == 11) "Фото отправлено в Mesh" else "Отправлено в Mesh"
            )
            return 1
        }

        override suspend fun markOutgoingPacketCorrupt(packetId: String): Int {
            val index = rows.indexOfFirst { it.packetId == packetId && it.routeLabel == "outgoing-pending" }
            if (index < 0) return 0
            rows[index] = rows[index].copy(routeLabel = "Не удалось восстановить отправку")
            return 1
        }

        override suspend fun markVoiceNotePacketAccepted(packetId: String): Int {
            val index = rows.indexOfFirst { it.packetId == packetId && it.routeLabel == "voice-note-pending" }
            if (index < 0) return 0
            rows[index] = rows[index].copy(routeLabel = "voice-note")
            inserted = rows[index]
            return 1
        }

        override suspend fun markVoiceNotePacketCorrupt(packetId: String): Int {
            val index = rows.indexOfFirst { it.packetId == packetId && it.routeLabel == "voice-note-pending" }
            if (index < 0) return 0
            rows[index] = rows[index].copy(routeLabel = "voice-note-corrupt")
            return 1
        }
    }
}
