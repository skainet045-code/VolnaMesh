package com.volnamesh.app.data.transport.wifi

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FilterInputStream

class SocketFrameCodecTest {
    @Test
    fun lengthPrefixedFramesRoundTripOverStream() {
        val first = byteArrayOf(1, 2, 3, 4)
        val second = ByteArray(8_192) { (it % 239).toByte() }
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { stream ->
            SocketFrameCodec.writeFrame(stream, first)
            SocketFrameCodec.writeFrame(stream, second)
        }

        DataInputStream(ByteArrayInputStream(output.toByteArray())).use { stream ->
            assertArrayEquals(first, SocketFrameCodec.readFrame(stream))
            assertArrayEquals(second, SocketFrameCodec.readFrame(stream))
        }
    }

    @Test
    fun readFrameHandlesTcpLikePartialReads() {
        val payload = ByteArray(4_097) { (it % 251).toByte() }
        val encoded = SocketFrameCodec.encodeFrame(payload)
        val fragmentedInput = object : FilterInputStream(ByteArrayInputStream(encoded)) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                return super.read(buffer, offset, minOf(length, 2))
            }
        }

        DataInputStream(fragmentedInput).use { stream ->
            assertArrayEquals(payload, SocketFrameCodec.readFrame(stream))
        }
    }

    @Test
    fun readFrameRejectsInvalidLengthsBeforeAllocatingPayload() {
        val negativeLength = byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte())
        val oversizedLength = byteArrayOf(0, 5, 0, 1)

        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.readFrame(DataInputStream(ByteArrayInputStream(negativeLength)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.readFrame(DataInputStream(ByteArrayInputStream(oversizedLength)))
        }
    }

    @Test
    fun readFrameRejectsTruncatedHeaderAndPayload() {
        assertThrows(EOFException::class.java) {
            SocketFrameCodec.readFrame(DataInputStream(ByteArrayInputStream(byteArrayOf(0, 0))))
        }
        assertThrows(EOFException::class.java) {
            SocketFrameCodec.readFrame(
                DataInputStream(ByteArrayInputStream(byteArrayOf(0, 0, 0, 3, 1, 2)))
            )
        }
    }

    @Test
    fun frameHeaderUsesFourByteLengthPrefix() {
        val encoded = SocketFrameCodec.encodeFrame(byteArrayOf(0x11, 0x22, 0x33))
        assertEquals(7, encoded.size)
        assertEquals(3, (encoded[0].toInt() shl 24) or
            ((encoded[1].toInt() and 0xff) shl 16) or
            ((encoded[2].toInt() and 0xff) shl 8) or
            (encoded[3].toInt() and 0xff))
    }

    @Test
    fun rejectsZeroAndOversizedFrameLengths() {
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.decodeFrame(byteArrayOf(0, 0, 0, 0))
        }
        val oversized = ByteArray(4).apply {
            this[0] = 0x00
            this[1] = 0x05
            this[2] = 0x00
            this[3] = 0x01
        }
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.decodeFrame(oversized)
        }
    }

    @Test
    fun rejectsTruncatedAndTrailingData() {
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.decodeFrame(byteArrayOf(0, 0, 0, 4, 1, 2))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.decodeFrame(byteArrayOf(0, 0, 0, 1, 1, 2))
        }
    }
}
