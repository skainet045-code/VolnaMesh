package com.volnamesh.app.domain.mesh

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.CRC32

data class PacketFragment(
    val transferId: UUID,
    val index: Int,
    val count: Int,
    val totalSize: Int,
    val crc32: Long,
    val payload: ByteArray
)

object PacketFragmenter {
    fun fragment(packetBytes: ByteArray, maxPayloadBytes: Int): List<PacketFragment> {
        require(maxPayloadBytes > 0)
        require(packetBytes.isNotEmpty() && packetBytes.size <= MAX_PACKET_BYTES)
        val count = (packetBytes.size + maxPayloadBytes - 1) / maxPayloadBytes
        require(count <= MAX_FRAGMENTS) { "Packet requires too many fragments" }
        val transferId = UUID.randomUUID()
        return (0 until count).map { index ->
            val start = index * maxPayloadBytes
            val end = minOf(start + maxPayloadBytes, packetBytes.size)
            val part = packetBytes.copyOfRange(start, end)
            val crc = CRC32().apply { update(part) }.value
            PacketFragment(transferId, index, count, packetBytes.size, crc, part)
        }
    }

    const val MAX_PACKET_BYTES = 300 * 1024
    const val MAX_FRAGMENTS = 4_096
}

/** Bounded in-memory reassembly. Invalid fragments never poison an existing transfer. */
class PacketReassembler(
    private val maxPendingTransfers: Int = 32,
    private val maxPacketBytes: Int = PacketFragmenter.MAX_PACKET_BYTES
) {
    private data class Transfer(
        val count: Int,
        val totalSize: Int,
        val parts: Array<ByteArray?>,
        var receivedBytes: Int = 0
    )

    private val transfers = LinkedHashMap<UUID, Transfer>(16, 0.75f, true)

    init {
        require(maxPendingTransfers > 0)
        require(maxPacketBytes > 0)
    }

    @Synchronized
    fun accept(fragment: PacketFragment): ByteArray? {
        require(fragment.count in 1..PacketFragmenter.MAX_FRAGMENTS)
        require(fragment.index in 0 until fragment.count)
        require(fragment.totalSize in 1..maxPacketBytes)
        require(fragment.payload.isNotEmpty())
        val crc = CRC32().apply { update(fragment.payload) }.value
        require(crc == fragment.crc32) { "Fragment CRC mismatch" }
        require(fragment.payload.size <= fragment.totalSize)

        var transfer = transfers[fragment.transferId]
        if (transfer == null) {
            while (transfers.size >= maxPendingTransfers) {
                val eldest = transfers.keys.iterator()
                if (eldest.hasNext()) transfers.remove(eldest.next())
            }
            transfer = Transfer(fragment.count, fragment.totalSize, arrayOfNulls(fragment.count))
            transfers[fragment.transferId] = transfer
        }
        require(transfer.count == fragment.count && transfer.totalSize == fragment.totalSize) {
            "Conflicting fragment metadata"
        }
        val previous = transfer.parts[fragment.index]
        if (previous != null) {
            require(previous.contentEquals(fragment.payload)) { "Conflicting duplicate fragment" }
            return null
        }
        require(transfer.receivedBytes + fragment.payload.size <= transfer.totalSize) {
            "Fragment data exceeds declared packet size"
        }
        transfer.parts[fragment.index] = fragment.payload.copyOf()
        transfer.receivedBytes += fragment.payload.size
        if (transfer.parts.any { it == null }) return null
        if (transfer.receivedBytes != transfer.totalSize) {
            // A complete but malformed transfer must not remain cached: otherwise
            // duplicate fragments can never repair it and the transfer slot is pinned.
            transfers.remove(fragment.transferId)
            throw IllegalArgumentException("Reassembled size mismatch")
        }

        val output = ByteArrayOutputStream(transfer.totalSize)
        transfer.parts.forEach { output.write(it!!) }
        transfers.remove(fragment.transferId)
        return output.toByteArray()
    }
}
