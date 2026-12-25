package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.PacketFragment
import com.volnamesh.app.domain.mesh.PacketFragmenter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32

/** Compact binary frame for transporting PacketFragment records over a GATT characteristic. */
object BlePacketFragmentCodec {
    private const val MAGIC = 0x564d4631 // "VMF1"
    private const val HEADER_BYTES = 34
    private const val ATT_WRITE_OVERHEAD_BYTES = 3
    private const val MAX_FRAME_BYTES = 512

    fun encode(fragment: PacketFragment): ByteArray {
        require(fragment.count in 1..PacketFragmenter.MAX_FRAGMENTS)
        require(fragment.index in 0 until fragment.count)
        require(fragment.totalSize in 1..PacketFragmenter.MAX_PACKET_BYTES)
        require(fragment.payload.isNotEmpty())
        val crc = CRC32().apply { update(fragment.payload) }.value
        require(crc == fragment.crc32) { "Fragment CRC does not match payload" }
        require(fragment.payload.size <= MAX_FRAME_BYTES - HEADER_BYTES)

        return ByteBuffer.allocate(HEADER_BYTES + fragment.payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .putLong(fragment.transferId.mostSignificantBits)
            .putLong(fragment.transferId.leastSignificantBits)
            .putShort(fragment.index.toShort())
            .putShort(fragment.count.toShort())
            .putInt(fragment.totalSize)
            .putInt(fragment.crc32.toInt())
            .putShort(fragment.payload.size.toShort())
            .put(fragment.payload)
            .array()
    }

    fun decode(frame: ByteArray): PacketFragment {
        require(frame.size in (HEADER_BYTES + 1)..MAX_FRAME_BYTES) { "Invalid GATT fragment frame size" }
        val buffer = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == MAGIC) { "Invalid GATT fragment magic" }

        val transferId = UUID(buffer.long, buffer.long)
        val index = buffer.short.toInt() and 0xffff
        val count = buffer.short.toInt() and 0xffff
        val totalSize = buffer.int
        val crc32 = buffer.int.toLong() and 0xffff_ffffL
        val payloadSize = buffer.short.toInt() and 0xffff

        require(count in 1..PacketFragmenter.MAX_FRAGMENTS)
        require(index in 0 until count)
        require(totalSize in 1..PacketFragmenter.MAX_PACKET_BYTES)
        require(payloadSize in 1..buffer.remaining())
        require(payloadSize == buffer.remaining()) { "Unexpected bytes after fragment payload" }

        val payload = ByteArray(payloadSize).also(buffer::get)
        val actualCrc = CRC32().apply { update(payload) }.value
        require(actualCrc == crc32) { "GATT fragment CRC mismatch" }

        return PacketFragment(
            transferId = transferId,
            index = index,
            count = count,
            totalSize = totalSize,
            crc32 = crc32,
            payload = payload
        )
    }

    fun maxFragmentPayloadBytes(mtu: Int): Int =
        requireNotNull(tryMaxFragmentPayloadBytes(mtu)) {
            "Negotiated GATT MTU is too small for the fragment header"
        }

    fun tryMaxFragmentPayloadBytes(mtu: Int): Int? {
        if (mtu < 23) return null
        val payloadSize = mtu - ATT_WRITE_OVERHEAD_BYTES - HEADER_BYTES
        return payloadSize.takeIf { it > 0 }
    }
}
