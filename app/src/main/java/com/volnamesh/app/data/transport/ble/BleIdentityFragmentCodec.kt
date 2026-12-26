package com.volnamesh.app.data.transport.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Small bounded envelope for identity-control values. The 11-byte header leaves
 * at least 9 bytes of payload at the minimum ATT MTU (23).
 */
internal object BleIdentityFragmentCodec {
    private const val MAGIC_0 = 0x56
    private const val MAGIC_1 = 0x49
    private const val HEADER_BYTES = 11
    const val MAX_MESSAGE_BYTES = 512
    const val MAX_FRAGMENTS = 64

    data class Fragment(
        val transferId: Int,
        val index: Int,
        val count: Int,
        val totalBytes: Int,
        val crc32: Long,
        val payload: ByteArray
    )

    fun fragment(message: ByteArray, mtu: Int, transferId: Int): List<ByteArray> {
        require(message.isNotEmpty() && message.size <= MAX_MESSAGE_BYTES)
        require(transferId in 0..255)
        val payloadLimit = mtu - 3 - HEADER_BYTES
        require(payloadLimit > 0) { "ATT MTU is too small for identity fragments" }
        val count = (message.size + payloadLimit - 1) / payloadLimit
        require(count in 1..MAX_FRAGMENTS)
        val crc = CRC32().apply { update(message) }.value
        return (0 until count).map { index ->
            val start = index * payloadLimit
            val end = minOf(message.size, start + payloadLimit)
            ByteBuffer.allocate(HEADER_BYTES + end - start).order(ByteOrder.BIG_ENDIAN)
                .put(MAGIC_0.toByte())
                .put(MAGIC_1.toByte())
                .put(transferId.toByte())
                .put(index.toByte())
                .put(count.toByte())
                .putShort(message.size.toShort())
                .putInt(crc.toInt())
                .put(message, start, end - start)
                .array()
        }
    }

    fun decode(bytes: ByteArray): Fragment {
        require(bytes.size > HEADER_BYTES)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require((buffer.get().toInt() and 0xff) == MAGIC_0)
        require((buffer.get().toInt() and 0xff) == MAGIC_1)
        val transferId = buffer.get().toInt() and 0xff
        val index = buffer.get().toInt() and 0xff
        val count = buffer.get().toInt() and 0xff
        val total = buffer.short.toInt() and 0xffff
        val crc = buffer.int.toLong() and 0xffffffffL
        require(count in 1..MAX_FRAGMENTS && index < count)
        require(total in 1..MAX_MESSAGE_BYTES)
        val payload = ByteArray(buffer.remaining()).also(buffer::get)
        require(payload.isNotEmpty() && payload.size <= total)
        return Fragment(transferId, index, count, total, crc, payload)
    }
}

internal class BleIdentityFragmentReassembler(
    private val maxTransfers: Int = 1
) {
    private data class Transfer(
        val count: Int,
        val totalBytes: Int,
        val crc32: Long,
        val parts: Array<ByteArray?> = arrayOfNulls(count),
        var receivedBytes: Int = 0
    )

    private val transfers = LinkedHashMap<Int, Transfer>()

    init {
        require(maxTransfers in 1..8)
    }

    @Synchronized
    fun accept(encoded: ByteArray): ByteArray? {
        val fragment = BleIdentityFragmentCodec.decode(encoded)
        var transfer = transfers[fragment.transferId]
        if (transfer == null) {
            if (transfers.size >= maxTransfers) {
                val oldest = transfers.keys.first()
                transfers.remove(oldest)
            }
            transfer = Transfer(fragment.count, fragment.totalBytes, fragment.crc32)
            transfers[fragment.transferId] = transfer
        }
        val metadataMatches =
            transfer.count == fragment.count &&
                transfer.totalBytes == fragment.totalBytes &&
                transfer.crc32 == fragment.crc32
        if (!metadataMatches) {
            transfers.remove(fragment.transferId)
            throw IllegalArgumentException("Identity fragment metadata changed during transfer")
        }

        val previous = transfer.parts[fragment.index]
        if (previous != null) {
            if (!previous.contentEquals(fragment.payload)) {
                transfers.remove(fragment.transferId)
                throw IllegalArgumentException("Conflicting duplicate identity fragment")
            }
            return null
        }
        if (transfer.receivedBytes + fragment.payload.size > transfer.totalBytes) {
            transfers.remove(fragment.transferId)
            throw IllegalArgumentException("Identity transfer exceeds declared size")
        }
        transfer.receivedBytes += fragment.payload.size
        transfer.parts[fragment.index] = fragment.payload.copyOf()
        if (transfer.parts.any { it == null }) return null

        // Retire the completed assembly before validating its final size/CRC. If
        // validation fails, a retransmission using this transfer ID can start cleanly.
        transfers.remove(fragment.transferId)
        val assembled = ByteArray(transfer.totalBytes)
        var offset = 0
        transfer.parts.forEach { part ->
            val bytes = requireNotNull(part)
            require(offset + bytes.size <= assembled.size)
            bytes.copyInto(assembled, offset)
            offset += bytes.size
        }
        require(offset == assembled.size) { "Identity transfer size mismatch" }
        val crc = CRC32().apply { update(assembled) }.value
        require(crc == transfer.crc32) { "Identity transfer CRC mismatch" }
        return assembled
    }

    @Synchronized
    fun clear() = transfers.clear()
}
