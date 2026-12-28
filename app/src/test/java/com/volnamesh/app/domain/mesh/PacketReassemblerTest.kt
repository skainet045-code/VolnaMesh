package com.volnamesh.app.domain.mesh

import java.util.UUID
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class PacketReassemblerTest {
    @Test
    fun malformedCompletedTransferIsRemovedSoSameTransferCanBeRetried() {
        val reassembler = PacketReassembler()
        val transferId = UUID(0L, 123L)

        assertNull(reassembler.accept(fragment(transferId, 0, 2, 5, byteArrayOf(1, 2))))
        try {
            reassembler.accept(fragment(transferId, 1, 2, 5, byteArrayOf(3, 4)))
            fail("Expected malformed reassembly to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: the completed transfer declares five bytes but contains four.
        }

        assertNull(reassembler.accept(fragment(transferId, 0, 2, 5, byteArrayOf(10, 11))))
        assertArrayEquals(
            byteArrayOf(10, 11, 12, 13, 14),
            reassembler.accept(fragment(transferId, 1, 2, 5, byteArrayOf(12, 13, 14)))
        )
    }

    private fun fragment(
        transferId: UUID,
        index: Int,
        count: Int,
        totalSize: Int,
        payload: ByteArray
    ) = PacketFragment(
        transferId = transferId,
        index = index,
        count = count,
        totalSize = totalSize,
        crc32 = CRC32().apply { update(payload) }.value,
        payload = payload
    )
}
