package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.PacketFragment
import com.volnamesh.app.domain.mesh.PacketFragmenter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32

/**
 * Compact GATT frame for a PacketFragment.
 *
 * The on-air transfer token is a 32-bit projection of the PacketFragment UUID.
 * Reassembly is isolated per connected peer, preventing token collisions between
 * different devices from mixing their fragments. A same-peer 32-bit collision is
 * still theoretically possible; end-to-end MeshPacket validation/authentication
 * must reject any resulting corrupted packet. Short frames remain possible at
 * the default ATT MTU 23.
 */
object BlePacketFragmentCodec {
    private const val MAGIC = 0x56 // "V"
    private const val HEADER_BYTES = 16
    private const val ATT_WRITE_OVERHEAD_BYTES = 3
    private const val MAX_FRAME_BYTES = 512

    fun encode(fragment: PacketFragment): ByteArray {
        require(fragment.count in 1..PacketFragmenter.MAX_FRAGMENTS)
        require(fragment.index in 0 until fragment.count)
        require(fragment.totalSize in 1..PacketFragmenter.MAX_PACKET_BYTES)
        require(fragment.payload.isNotEmpty())
        require(fragment.payload.size <= MAX_FRAME_BYTES - HEADER_BYTES)

        val crc = CRC32().apply { update(fragment.payload) }.value
        require(crc == fragment.crc32) { "Fragment CRC does not match payload" }

        val transferToken = fragment.transferId.leastSignificantBits.toInt()
        return ByteBuffer.allocate(HEADER_BYTES + fragment.payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC.toByte())
            .putInt(transferToken)
            .putShort(fragment.index.toShort())
            .putShort(fragment.count.toShort())
            .put((fragment.totalSize ushr 16).toByte())
            .put((fragment.totalSize ushr 8).toByte())
            .put(fragment.totalSize.toByte())
            .putInt(fragment.crc32.toInt())
            .put(fragment.payload)
            .array()
    }

    fun decode(frame: ByteArray): PacketFragment {
        require(frame.size in (HEADER_BYTES + 1)..MAX_FRAME_BYTES) {
            "Invalid GATT fragment frame size"
        }
        val buffer = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN)
        require((buffer.get().toInt() and 0xff) == MAGIC) { "Invalid GATT fragment magic" }

        val transferToken = buffer.int.toLong() and 0xffff_ffffL
        val index = buffer.short.toInt() and 0xffff
        val count = buffer.short.toInt() and 0xffff
        val totalSize =
            ((buffer.get().toInt() and 0xff) shl 16) or
                ((buffer.get().toInt() and 0xff) shl 8) or
                (buffer.get().toInt() and 0xff)
        val crc32 = buffer.int.toLong() and 0xffff_ffffL

        require(count in 1..PacketFragmenter.MAX_FRAGMENTS)
        require(index in 0 until count)
        require(totalSize in 1..PacketFragmenter.MAX_PACKET_BYTES)
        require(buffer.hasRemaining()) { "GATT fragment payload is empty" }

        val payload = ByteArray(buffer.remaining()).also(buffer::get)
        val actualCrc = CRC32().apply { update(payload) }.value
        require(actualCrc == crc32) { "GATT fragment CRC mismatch" }

        return PacketFragment(
            transferId = UUID(0L, transferToken),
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
