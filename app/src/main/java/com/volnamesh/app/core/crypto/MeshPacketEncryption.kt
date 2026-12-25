package com.volnamesh.app.core.crypto

import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID
import javax.crypto.SecretKey

/** Binds ciphertext to its immutable routing/header fields using AES-GCM AAD. */
class MeshPacketEncryption(
    private val cipher: MeshPayloadCipher = MeshPayloadCipher()
) {
    fun seal(
        plaintext: ByteArray,
        key: SecretKey,
        senderId: String,
        recipientId: String = MeshPacket.BROADCAST_RECIPIENT,
        channelId: Int,
        payloadType: MeshPayloadType,
        packetId: UUID = UUID.randomUUID(),
        timestampEpochMillis: Long = System.currentTimeMillis()
    ): MeshPacket {
        val aad = associatedData(packetId, senderId, recipientId, channelId, payloadType, timestampEpochMillis)
        val encrypted = cipher.encrypt(plaintext, key, aad)
        return MeshPacket(
            packetId = packetId,
            senderId = senderId,
            recipientId = recipientId,
            channelId = channelId,
            payloadType = payloadType,
            timestampEpochMillis = timestampEpochMillis,
            nonce = encrypted.nonce,
            encryptedPayload = encrypted.ciphertext
        )
    }

    fun open(packet: MeshPacket, key: SecretKey): ByteArray =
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
            data.writeLong(packetId.mostSignificantBits)
            data.writeLong(packetId.leastSignificantBits)
            data.writeUTF(senderId)
            data.writeUTF(recipientId)
            data.writeInt(channelId)
            data.writeInt(payloadType.wireValue)
            data.writeLong(timestampEpochMillis)
        }
        return output.toByteArray()
    }
}
