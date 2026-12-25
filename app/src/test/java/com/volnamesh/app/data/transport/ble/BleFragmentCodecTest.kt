package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.PacketFragmenter
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class BleFragmentCodecTest {

    @Test
    fun roundTripsFragmentMetadataAndPayload() {
        val original = PacketFragmenter.fragment(ByteArray(513) { (it % 127).toByte() }, 200)[1]
        val decoded = BleFragmentCodec.decode(BleFragmentCodec.encode(original))

        assertEquals(original.transferId, decoded.transferId)
        assertEquals(original.index, decoded.index)
        assertEquals(original.count, decoded.count)
        assertEquals(original.totalSize, decoded.totalSize)
        assertEquals(original.crc32, decoded.crc32)
        assertArrayEquals(original.payload, decoded.payload)
    }

    @Test
    fun rejectsCrcMismatchAndTrailingBytes() {
        val fragment = PacketFragmenter.fragment(byteArrayOf(1, 2, 3, 4), 2).first()
        val encoded = BleFragmentCodec.encode(fragment)
        val corrupted = encoded.copyOf().apply {
            this[this.lastIndex] = (this.last().toInt() xor 0x7f).toByte()
        }

        assertThrows(IllegalArgumentException::class.java) {
            BleFragmentCodec.decode(corrupted)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BleFragmentCodec.decode(encoded + byteArrayOf(0))
        }
    }

    @Test
    fun rejectsInvalidFragmentMetadataAndOversizedPayload() {
        val transferId = UUID.randomUUID()
        val invalidIndex = BleFragmentCodec.Frame(
            transferId = transferId,
            index = 2,
            count = 2,
            totalSize = 4,
            crc32 = 0L,
            payload = byteArrayOf(1, 2)
        )
        assertThrows(IllegalArgumentException::class.java) {
            BleFragmentCodec.encode(invalidIndex)
        }

        val oversized = BleFragmentCodec.Frame(
            transferId = transferId,
            index = 0,
            count = 1,
            totalSize = BleFragmentCodec.MAX_FRAGMENT_PAYLOAD_BYTES + 1,
            crc32 = 0L,
            payload = ByteArray(BleFragmentCodec.MAX_FRAGMENT_PAYLOAD_BYTES + 1)
        )
        assertThrows(IllegalArgumentException::class.java) {
            BleFragmentCodec.encode(oversized)
        }
    }
}
