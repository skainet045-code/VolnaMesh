package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertThrows

class BleIdentityFragmentCodecTest {
    @Test
    fun minimumAttMtuReassemblesLargeHelloAndProofOutOfOrder() {
        val message = ByteArray(180) { (it * 17).toByte() }
        val frames = BleIdentityFragmentCodec.fragment(message, mtu = 23, transferId = 7)
        assertTrue(frames.size > 1)
        assertTrue(frames.all { it.size <= 20 })

        val reassembler = BleIdentityFragmentReassembler()
        var result: ByteArray? = null
        frames.reversed().forEach { frame ->
            val assembled = reassembler.accept(frame)
            if (assembled != null) result = assembled
        }
        assertArrayEquals(message, result)
    }

    @Test
    fun identicalDuplicateIsIgnored() {
        val frames = BleIdentityFragmentCodec.fragment(ByteArray(80) { it.toByte() }, 23, 1)
        val reassembler = BleIdentityFragmentReassembler()
        assertNull(reassembler.accept(frames.first()))
        assertNull(reassembler.accept(frames.first()))
        var complete: ByteArray? = null
        frames.drop(1).forEach { complete = reassembler.accept(it) ?: complete }
        assertEquals(80, complete?.size)
    }

    @Test
    fun conflictingDuplicateIsRejectedAndTransferCanRestart() {
        val message = ByteArray(80) { it.toByte() }
        val frames = BleIdentityFragmentCodec.fragment(message, 23, 4)
        val reassembler = BleIdentityFragmentReassembler()
        assertNull(reassembler.accept(frames.first()))
        val conflicting = frames.first().copyOf().also {
            it[it.lastIndex] = (it.last() + 1).toByte()
        }
        assertThrows(IllegalArgumentException::class.java) {
            reassembler.accept(conflicting)
        }
        var recovered: ByteArray? = null
        frames.forEach { recovered = reassembler.accept(it) ?: recovered }
        assertArrayEquals(message, recovered)
    }

    @Test
    fun metadataChangeIsRejectedAndTransferCanRestart() {
        val message = ByteArray(80) { it.toByte() }
        val frames = BleIdentityFragmentCodec.fragment(message, 23, 5)
        val reassembler = BleIdentityFragmentReassembler()
        assertNull(reassembler.accept(frames.first()))
        val changedMetadata = frames[1].copyOf().also {
            it[4] = (it[4].toInt() - 1).toByte()
        }
        assertThrows(IllegalArgumentException::class.java) {
            reassembler.accept(changedMetadata)
        }
        var recovered: ByteArray? = null
        frames.forEach { recovered = reassembler.accept(it) ?: recovered }
        assertArrayEquals(message, recovered)
    }

    @Test
    fun corruptedPayloadFailsCrc() {
        val message = ByteArray(90) { it.toByte() }
        val frames = BleIdentityFragmentCodec.fragment(message, 23, 2).map { it.copyOf() }
        frames.last()[frames.last().lastIndex] = (frames.last().last() + 1).toByte()
        val reassembler = BleIdentityFragmentReassembler()
        assertThrows(IllegalArgumentException::class.java) {
            frames.forEach { reassembler.accept(it) }
        }

        // A failed completed assembly must not poison this transfer ID.
        var recovered: ByteArray? = null
        BleIdentityFragmentCodec.fragment(message, 23, 2)
            .forEach { recovered = reassembler.accept(it) ?: recovered }
        assertArrayEquals(message, recovered)
    }

    @Test
    fun malformedAndOversizedMessagesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BleIdentityFragmentCodec.fragment(ByteArray(513), 23, 3)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BleIdentityFragmentCodec.decode(byteArrayOf(0x56, 0x49))
        }
    }
}
