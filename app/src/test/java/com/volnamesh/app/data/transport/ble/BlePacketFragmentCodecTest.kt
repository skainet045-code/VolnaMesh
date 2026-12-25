package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.domain.mesh.PacketFragmenter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlePacketFragmentCodecTest {
    @Test
    fun fragmentCodecRoundTripsAndReassemblesPacket() {
        val original = ByteArray(1_200) { (it % 251).toByte() }
        val fragments = PacketFragmenter.fragment(original, 350)
        val decoded = fragments.map { BlePacketFragmentCodec.decode(BlePacketFragmentCodec.encode(it)) }
        assertEquals(fragments.size, decoded.size)

        val reassembler = com.volnamesh.app.domain.mesh.PacketReassembler()
        var packet: ByteArray? = null
        decoded.reversed().forEach { fragment ->
            val completed = reassembler.accept(fragment)
            if (completed != null) packet = completed
        }
        assertNotNull(packet)
        assertArrayEquals(original, packet)
    }

    @Test
    fun defaultMtu23CanCarryShortPacketFragments() {
        val original = ByteArray(100) { it.toByte() }
        val fragments = PacketFragmenter.fragment(
            original,
            BlePacketFragmentCodec.maxFragmentPayloadBytes(23)
        )
        assertTrue(fragments.size > 1)
        val decoded = fragments.map { BlePacketFragmentCodec.decode(BlePacketFragmentCodec.encode(it)) }
        val reassembler = com.volnamesh.app.domain.mesh.PacketReassembler()
        var result: ByteArray? = null
        decoded.reversed().forEach { part ->
            result = reassembler.accept(part) ?: result
        }
        assertArrayEquals(original, result)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedFrame() {
        BlePacketFragmentCodec.decode(byteArrayOf(0x56, 0x4d, 0x46, 0x31))
    }

    @Test
    fun mtuBudgetAccountsForAttAndFragmentHeaders() {
        assertEquals(493, BlePacketFragmentCodec.maxFragmentPayloadBytes(512))
        assertEquals(4, BlePacketFragmentCodec.maxFragmentPayloadBytes(23))
    }
}
