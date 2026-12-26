package com.volnamesh.app.domain.mesh

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/** Replay-store contract for experimental V2 packets; deliberately separate from V1. */
interface MeshPacketV2ReplayStore {
    suspend fun markIfNew(
        packet: MeshPacketV2,
        observedAtEpochMillis: Long = System.currentTimeMillis()
    ): Boolean
}

/**
 * Stable SHA-256 fingerprint of immutable V2 authenticated content.
 * The protocol marker/version and full 128-bit identities are included.
 * TTL is excluded because relay nodes decrement it.
 */
object MeshPacketV2Fingerprint {
    private const val MAGIC = 0x564D5348
    private const val VERSION = 2
    private const val NODE_ID_BYTES = 16
    private const val BROADCAST = 0
    private const val UNICAST = 1

    fun compute(packet: MeshPacketV2): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { data ->
            data.writeInt(MAGIC)
            data.writeByte(VERSION)
            data.writeLong(packet.packetId.mostSignificantBits)
            data.writeLong(packet.packetId.leastSignificantBits)
            data.write(hexToBytes(packet.senderId))
            if (packet.recipientId == MeshPacketV2.BROADCAST_RECIPIENT) {
                data.writeByte(BROADCAST)
            } else {
                data.writeByte(UNICAST)
                data.write(hexToBytes(packet.recipientId))
            }
            data.writeInt(packet.channelId)
            data.writeInt(packet.payloadType.wireValue)
            data.writeLong(packet.timestampEpochMillis)
            data.writeInt(packet.nonce.size)
            data.write(packet.nonce)
            data.writeInt(packet.encryptedPayload.size)
            data.write(packet.encryptedPayload)
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun hexToBytes(value: String): ByteArray =
        ByteArray(NODE_ID_BYTES) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
}
