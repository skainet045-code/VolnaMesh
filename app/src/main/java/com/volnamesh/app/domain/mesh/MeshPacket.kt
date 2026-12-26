package com.volnamesh.app.domain.mesh

import java.util.UUID

enum class MeshPayloadType(val wireValue: Int) {
    TEXT(1), CONTROL(2), VOICE(3), SOS(4), FILE(5), PTT_AUDIO(6), VOICE_NOTE(7), IMAGE_WEBP(8), GROUP_LOCATION(9), SOS_BEACON(10), SOS_BEACON_TEXT(11);

    companion object {
        fun fromWireValue(value: Int): MeshPayloadType =
            entries.firstOrNull { it.wireValue == value }
                ?: throw IllegalArgumentException("Unknown payload type: $value")
    }
}

/** Immutable protocol envelope. Payload bytes must already be authenticated ciphertext. */
data class MeshPacket(
    val packetId: UUID = UUID.randomUUID(),
    val senderId: String,
    val recipientId: String = BROADCAST_RECIPIENT,
    val channelId: Int,
    val ttl: Int = DEFAULT_TTL,
    val payloadType: MeshPayloadType,
    val timestampEpochMillis: Long = System.currentTimeMillis(),
    val nonce: ByteArray,
    val encryptedPayload: ByteArray
) {
    init {
        require(senderId.isNotBlank() && senderId.toByteArray(Charsets.UTF_8).size <= MAX_NODE_ID_BYTES)
        require(recipientId.isNotBlank() && recipientId.toByteArray(Charsets.UTF_8).size <= MAX_NODE_ID_BYTES)
        require(channelId in MIN_CHANNEL_ID..MAX_CHANNEL_ID)
        require(ttl in 0..MAX_TTL)
        require(timestampEpochMillis >= 0)
        require(nonce.size == NONCE_BYTES)
        require(encryptedPayload.size <= MAX_CIPHERTEXT_BYTES)
    }

    fun forwarded(): MeshPacket? =
        if (ttl <= 1) null else copy(ttl = ttl - 1)

    companion object {
        const val BROADCAST_RECIPIENT = "*"
        const val DEFAULT_TTL = 5
        const val MAX_TTL = 5
        const val MIN_CHANNEL_ID = 1
        const val MAX_CHANNEL_ID = 99
        const val NONCE_BYTES = 12
        const val MAX_NODE_ID_BYTES = 64
        const val MAX_CIPHERTEXT_BYTES = 256 * 1024
    }
}
