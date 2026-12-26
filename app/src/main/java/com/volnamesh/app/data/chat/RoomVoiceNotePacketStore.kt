package com.volnamesh.app.data.chat

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType

/**
 * Persists encrypted outgoing voice-note packets before any transport attempt.
 * The archive contains only authenticated wire packets, never decoded PCM.
 */
interface VoiceNotePacketStore {
    suspend fun persist(packet: MeshPacket, sessionId: Long)
}

class RoomVoiceNotePacketStore(
    private val dao: ChatMessageDao
) : VoiceNotePacketStore {
    override suspend fun persist(packet: MeshPacket, sessionId: Long) {
        require(packet.payloadType == MeshPayloadType.VOICE_NOTE)
        require(sessionId >= 0L)
        dao.insert(
            ChatMessageEntity(
                packetId = packet.packetId.toString(),
                channelId = packet.channelId,
                senderId = packet.senderId,
                recipientId = packet.recipientId,
                conversationId = "voice-note:${packet.channelId}:${packet.senderId}:$sessionId",
                payloadType = packet.payloadType.wireValue,
                timestampEpochMillis = packet.timestampEpochMillis,
                encodedPacket = MeshPacketCodec.encode(packet),
                routeLabel = "voice-note"
            )
        )
    }
}
