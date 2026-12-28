package com.volnamesh.app.domain.mesh

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Versioned, length-bounded binary wire format. */
object MeshPacketCodec {
    private const val MAGIC = 0x564D5348 // VMSH
    private const val VERSION = 1
    private const val MAX_PACKET_BYTES = 300 * 1024

    fun encode(packet: MeshPacket): ByteArray {
        val sender = packet.senderId.toByteArray(StandardCharsets.UTF_8)
        val recipient = packet.recipientId.toByteArray(StandardCharsets.UTF_8)
        require(sender.size <= MeshPacket.MAX_NODE_ID_BYTES)
        require(recipient.size <= MeshPacket.MAX_NODE_ID_BYTES)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeByte(VERSION)
            data.writeLong(packet.packetId.mostSignificantBits)
            data.writeLong(packet.packetId.leastSignificantBits)
            data.writeByte(sender.size)
            data.write(sender)
            data.writeByte(recipient.size)
            data.write(recipient)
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

    fun decode(bytes: ByteArray): MeshPacket {
        require(bytes.size in MIN_PACKET_BYTES..MAX_PACKET_BYTES) { "Invalid packet size" }
        val input = DataInputStream(ByteArrayInputStream(bytes))
        try {
            require(input.readInt() == MAGIC) { "Invalid packet magic" }
            require(input.readUnsignedByte() == VERSION) { "Unsupported protocol version" }
            val id = UUID(input.readLong(), input.readLong())
            val sender = readString(input)
            val recipient = readString(input)
            val channel = input.readUnsignedByte()
            val ttl = input.readUnsignedByte()
            val type = MeshPayloadType.fromWireValue(input.readUnsignedByte())
            val timestamp = input.readLong()
            val nonce = ByteArray(MeshPacket.NONCE_BYTES).also(input::readFully)
            val payloadLength = input.readInt()
            require(payloadLength in 0..MeshPacket.MAX_CIPHERTEXT_BYTES)
            require(payloadLength == input.available()) { "Payload length mismatch or trailing bytes" }
            val payload = ByteArray(payloadLength).also(input::readFully)
            return MeshPacket(id, sender, recipient, channel, ttl, type, timestamp, nonce, payload)
        } catch (e: EOFException) {
            throw IllegalArgumentException("Truncated MeshPacket", e)
        }
    }

    private fun readString(input: DataInputStream): String {
        val size = input.readUnsignedByte()
        require(size in 1..MeshPacket.MAX_NODE_ID_BYTES)
        val bytes = ByteArray(size).also(input::readFully)
        return StandardCharsets.UTF_8.newDecoder()
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }

    private const val MIN_PACKET_BYTES = 4 + 1 + 16 + 1 + 1 + 1 + 1 + 1 + 8 + 12 + 4
}
