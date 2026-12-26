package com.volnamesh.app.domain.mesh

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.UUID

/**
 * Isolated Mesh wire protocol v2 model.
 *
 * It is intentionally not accepted by MeshPacketCodec and is not yet used by
 * transports, encryption, persistence, or application routing.
 */
data class MeshPacketV2(
    val packetId: UUID,
    val senderId: String,
    /** "*" means broadcast; otherwise this is a full 128-bit node ID. */
    val recipientId: String,
    val channelId: Int,
    val ttl: Int,
    val payloadType: MeshPayloadType,
    val timestampEpochMillis: Long,
    val nonce: ByteArray,
    val encryptedPayload: ByteArray
) {
    init {
        require(senderId.matches(NODE_ID_PATTERN)) { "Sender must be a 128-bit lowercase node ID" }
        require(recipientId == BROADCAST_RECIPIENT || recipientId.matches(NODE_ID_PATTERN)) {
            "Recipient must be broadcast or a 128-bit lowercase node ID"
        }
        require(channelId in MeshPacket.MIN_CHANNEL_ID..MeshPacket.MAX_CHANNEL_ID)
        require(ttl in 0..MeshPacket.MAX_TTL)
        require(timestampEpochMillis >= 0)
        require(nonce.size == MeshPacket.NONCE_BYTES)
        require(encryptedPayload.size <= MeshPacket.MAX_CIPHERTEXT_BYTES)
    }

    companion object {
        const val BROADCAST_RECIPIENT = "*"
        private val NODE_ID_PATTERN = Regex("[a-f0-9]{32}")
    }
}

/**
 * Strict binary codec for the experimental VMSH v2 envelope.
 *
 * Layout: magic, version, UUID, 16-byte sender, recipient kind, optional
 * 16-byte unicast recipient, channel, TTL, payload type, timestamp,
 * 12-byte nonce, ciphertext length, ciphertext.
 */
object MeshPacketV2Codec {
    private const val MAGIC = 0x564D5348 // VMSH
    private const val VERSION = 2
    private const val BROADCAST = 0
    private const val UNICAST = 1
    private const val NODE_ID_BYTES = 16
    private const val MAX_PACKET_BYTES = 300 * 1024
    private const val FIXED_BROADCAST_BYTES = 4 + 1 + 16 + NODE_ID_BYTES + 1 + 1 + 1 + 1 + 8 + 12 + 4

    fun encode(packet: MeshPacketV2): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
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
            data.writeByte(packet.channelId)
            data.writeByte(packet.ttl)
            data.writeByte(packet.payloadType.wireValue)
            data.writeLong(packet.timestampEpochMillis)
            data.write(packet.nonce)
            data.writeInt(packet.encryptedPayload.size)
            data.write(packet.encryptedPayload)
        }
        return output.toByteArray().also { require(it.size <= MAX_PACKET_BYTES) }
    }

    fun decode(bytes: ByteArray): MeshPacketV2 {
        require(bytes.size in FIXED_BROADCAST_BYTES..MAX_PACKET_BYTES) { "Invalid v2 packet size" }
        val input = DataInputStream(ByteArrayInputStream(bytes))
        try {
            require(input.readInt() == MAGIC) { "Invalid packet magic" }
            require(input.readUnsignedByte() == VERSION) { "Unsupported protocol version" }
            val packetId = UUID(input.readLong(), input.readLong())
            val senderId = readNodeId(input)
            val recipientId = when (input.readUnsignedByte()) {
                BROADCAST -> MeshPacketV2.BROADCAST_RECIPIENT
                UNICAST -> readNodeId(input)
                else -> throw IllegalArgumentException("Invalid recipient kind")
            }
            val channelId = input.readUnsignedByte()
            val ttl = input.readUnsignedByte()
            val payloadType = MeshPayloadType.fromWireValue(input.readUnsignedByte())
            val timestamp = input.readLong()
            val nonce = ByteArray(MeshPacket.NONCE_BYTES).also(input::readFully)
            val payloadLength = input.readInt()
            require(payloadLength in 0..MeshPacket.MAX_CIPHERTEXT_BYTES)
            require(payloadLength == input.available()) { "Payload length mismatch or trailing bytes" }
            val payload = ByteArray(payloadLength).also(input::readFully)
            return MeshPacketV2(
                packetId, senderId, recipientId, channelId, ttl,
                payloadType, timestamp, nonce, payload
            )
        } catch (error: EOFException) {
            throw IllegalArgumentException("Truncated MeshPacket v2", error)
        }
    }

    private fun readNodeId(input: DataInputStream): String =
        ByteArray(NODE_ID_BYTES).also(input::readFully).toLowerHex()

    private fun hexToBytes(value: String): ByteArray =
        ByteArray(NODE_ID_BYTES) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }

    private fun ByteArray.toLowerHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
}
