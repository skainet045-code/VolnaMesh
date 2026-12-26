package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.PacketFragment
import java.util.UUID
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlePeerPacketReassemblyTest {
    @Test
    fun sameTransferTokenFromDifferentPeersIsReassembledIndependently() {
        val reassembly = BlePeerPacketReassembly()
        val transferId = UUID(0L, 42L)
        val peerA = byteArrayOf(1, 2, 3)
        val peerB = byteArrayOf(7, 8, 9)

        assertArrayEquals(peerA, reassembly.accept("AA:AA", fragment(transferId, 0, 1, peerA)))
        assertArrayEquals(peerB, reassembly.accept("BB:BB", fragment(transferId, 0, 1, peerB)))
    }

    @Test
    fun interleavedFragmentsWithSameTokenCannotCrossPeerBoundaries() {
        val reassembly = BlePeerPacketReassembly()
        val transferId = UUID(0L, 0x1234L)
        val a0 = byteArrayOf(1, 2)
        val a1 = byteArrayOf(3, 4)
        val b0 = byteArrayOf(5, 6)
        val b1 = byteArrayOf(7, 8)

        assertNull(reassembly.accept("AA:AA", fragment(transferId, 0, 2, a0, totalSize = 4)))
        assertArrayEquals(null, reassembly.accept("BB:BB", fragment(transferId, 0, 2, b0, totalSize = 4)))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), reassembly.accept("AA:AA", fragment(transferId, 1, 2, a1, totalSize = 4)))
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), reassembly.accept("BB:BB", fragment(transferId, 1, 2, b1, totalSize = 4)))
    }

    @Test
    fun disconnectRemovesOnlyThatPeersPartialTransfers() {
        val reassembly = BlePeerPacketReassembly()
        val transferId = UUID(0L, 77L)
        val a0 = byteArrayOf(1, 2)
        val b0 = byteArrayOf(3, 4)

        reassembly.accept("AA:AA", fragment(transferId, 0, 2, a0, totalSize = 4))
        reassembly.accept("BB:BB", fragment(transferId, 0, 2, b0, totalSize = 4))
        reassembly.removePeer("AA:AA")

        assertArrayEquals(byteArrayOf(3, 4, 5, 6), reassembly.accept("BB:BB", fragment(transferId, 1, 2, byteArrayOf(5, 6), totalSize = 4)))
        assertArrayEquals(null, reassembly.accept("AA:AA", fragment(transferId, 1, 2, byteArrayOf(7, 8), totalSize = 4)))
    }

    private fun fragment(
        transferId: UUID,
        index: Int,
        count: Int,
        payload: ByteArray,
        totalSize: Int = payload.size
    ): PacketFragment = PacketFragment(
        transferId = transferId,
        index = index,
        count = count,
        totalSize = totalSize,
        crc32 = CRC32().apply { update(payload) }.value,
        payload = payload
    )
}
