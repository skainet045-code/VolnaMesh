package com.volnamesh.app.core.crypto

import com.volnamesh.app.domain.mesh.MeshPacketV2
import com.volnamesh.app.domain.mesh.MeshPayloadType
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID
import javax.crypto.SecretKey

/**
 * AES-GCM protection for the experimental V2 packet format.
 *
 * The V2 marker and complete 128-bit routing identities are authenticated as
 * AAD. TTL is deliberately excluded because relays decrement it in transit.
 * This class is not wired into the production transport or router yet.
 */
class MeshPacketV2Encryption(
    private val cipher: MeshPayloadCipher = MeshPayloadCipher()
) {
    fun seal(
        plaintext: ByteArray,
        key: SecretKey,
        senderId: String,
        recipientId: String = MeshPacketV2.BROADCAST_RECIPIENT,
        channelId: Int,
        payloadType: MeshPayloadType,
        packetId: UUID = UUID.randomUUID(),
        timestampEpochMillis: Long = System.currentTimeMillis(),
        ttl: Int = 5
    ): MeshPacketV2 {
        val aad = associatedData(
            packetId, senderId, recipientId, channelId, payloadType, timestampEpochMillis
        )
        val encrypted = cipher.encrypt(plaintext, key, aad)
        return MeshPacketV2(
            packetId = packetId,
            senderId = senderId,
            recipientId = recipientId,
            channelId = channelId,
            ttl = ttl,
            payloadType = payloadType,
            timestampEpochMillis = timestampEpochMillis,
            nonce = encrypted.nonce,
            encryptedPayload = encrypted.ciphertext
        )
    }

    fun open(packet: MeshPacketV2, key: SecretKey): ByteArray =
        cipher.decrypt(
            MeshPayloadCipher.EncryptedPayload(packet.nonce, packet.encryptedPayload),
            key,
            associatedData(
                packet.packetId,
                packet.senderId,
                packet.recipientId,
                packet.channelId,
                packet.payloadType,
                packet.timestampEpochMillis
            )
        )

    private fun associatedData(
        packetId: UUID,
        senderId: String,
        recipientId: String,
        channelId: Int,
        payloadType: MeshPayloadType,
        timestampEpochMillis: Long
    ): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeByte(VERSION)
            data.writeLong(packetId.mostSignificantBits)
            data.writeLong(packetId.leastSignificantBits)
            data.write(hexToBytes(senderId))
            if (recipientId == MeshPacketV2.BROADCAST_RECIPIENT) {
                data.writeByte(BROADCAST)
            } else {
                data.writeByte(UNICAST)
                data.write(hexToBytes(recipientId))
            }
            data.writeByte(channelId)
            data.writeByte(payloadType.wireValue)
            data.writeLong(timestampEpochMillis)
        }
        return output.toByteArray()
    }

    private fun hexToBytes(value: String): ByteArray =
        ByteArray(NODE_ID_BYTES) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }

    private companion object {
        const val MAGIC = 0x564D5348
        const val VERSION = 2
        const val BROADCAST = 0
        const val UNICAST = 1
        const val NODE_ID_BYTES = 16
    }
}
