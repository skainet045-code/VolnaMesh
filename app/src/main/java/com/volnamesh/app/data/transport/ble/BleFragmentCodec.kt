package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.PacketFragment
import com.volnamesh.app.domain.mesh.PacketFragmenter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.UUID
import java.util.zip.CRC32

/** Strict binary BLE frame codec; CRC32 is error detection, not authentication. */
object BleFragmentCodec {
    private const val MAGIC = 0x564D4246 // VMBF
    private const val VERSION = 1
    private const val HEADER_BYTES = 35
    const val MAX_FRAGMENT_PAYLOAD_BYTES = 460
    private const val CRC32_MAX = 0xFFFF_FFFFL

    data class Frame(
        val transferId: UUID,
        val index: Int,
        val count: Int,
        val totalSize: Int,
        val crc32: Long,
        val payload: ByteArray
    )

    fun encode(fragment: PacketFragment): ByteArray = encode(
        Frame(fragment.transferId, fragment.index, fragment.count, fragment.totalSize, fragment.crc32, fragment.payload)
    )

    fun encode(frame: Frame): ByteArray {
        validate(frame)
        val output = ByteArrayOutputStream(HEADER_BYTES + frame.payload.size)
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeByte(VERSION)
            data.writeLong(frame.transferId.mostSignificantBits)
            data.writeLong(frame.transferId.leastSignificantBits)
            data.writeShort(frame.index)
            data.writeShort(frame.count)
            data.writeInt(frame.totalSize)
            data.writeInt(frame.crc32.toInt())
            data.writeShort(frame.payload.size)
            data.write(frame.payload)
        }
        return output.toByteArray()
    }

    fun decode(bytes: ByteArray): PacketFragment {
        require(bytes.size in (HEADER_BYTES + 1)..(HEADER_BYTES + MAX_FRAGMENT_PAYLOAD_BYTES)) {
            "Invalid BLE fragment frame size"
        }
        val input = DataInputStream(ByteArrayInputStream(bytes))
        try {
            require(input.readInt() == MAGIC) { "Invalid BLE fragment magic" }
            require(input.readUnsignedByte() == VERSION) { "Unsupported BLE fragment version" }
            val transferId = UUID(input.readLong(), input.readLong())
            val index = input.readUnsignedShort()
            val count = input.readUnsignedShort()
            val totalSize = input.readInt()
            val crc32 = input.readInt().toLong() and CRC32_MAX
            val payloadSize = input.readUnsignedShort()
            require(payloadSize in 1..MAX_FRAGMENT_PAYLOAD_BYTES)
            require(payloadSize == input.available()) { "BLE fragment payload length mismatch" }
            val payload = ByteArray(payloadSize).also(input::readFully)
            val frame = Frame(transferId, index, count, totalSize, crc32, payload)
            validate(frame)
            return PacketFragment(transferId, index, count, totalSize, crc32, payload)
        } catch (e: EOFException) {
            throw IllegalArgumentException("Truncated BLE fragment frame", e)
        }
    }

    private fun validate(frame: Frame) {
        require(frame.count in 1..PacketFragmenter.MAX_FRAGMENTS)
        require(frame.index in 0 until frame.count)
        require(frame.totalSize in 1..PacketFragmenter.MAX_PACKET_BYTES)
        require(frame.payload.size in 1..MAX_FRAGMENT_PAYLOAD_BYTES)
        require(frame.payload.size <= frame.totalSize)
        require(frame.crc32 in 0..CRC32_MAX)
        val actualCrc = CRC32().apply { update(frame.payload) }.value
        require(actualCrc == frame.crc32) { "BLE fragment CRC32 mismatch" }
    }
}
