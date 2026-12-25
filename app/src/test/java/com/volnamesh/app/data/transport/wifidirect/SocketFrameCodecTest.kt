package com.volnamesh.app.data.transport.wifidirect

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class SocketFrameCodecTest {
    @Test
    fun frameUsesBigEndianLengthPrefixAndRoundTrips() {
        val payload = byteArrayOf(1, 2, 3)
        val frame = SocketFrameCodec.encode(payload)

        assertArrayEquals(byteArrayOf(0, 0, 0, 3, 1, 2, 3), frame)
        assertArrayEquals(payload, SocketFrameCodec.readFrame(ByteArrayInputStream(frame)))
    }

    @Test
    fun readsMultipleFramesAndReturnsNullAtCleanEof() {
        val first = byteArrayOf(5, 6, 7)
        val second = byteArrayOf(9, 8)
        val input = ByteArrayInputStream(SocketFrameCodec.encode(first) + SocketFrameCodec.encode(second))

        assertArrayEquals(first, SocketFrameCodec.readFrame(input))
        assertArrayEquals(second, SocketFrameCodec.readFrame(input))
        assertNull(SocketFrameCodec.readFrame(input))
    }

    @Test
    fun rejectsTruncatedHeaderAndPayload() {
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.readFrame(ByteArrayInputStream(byteArrayOf(0, 0)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.readFrame(ByteArrayInputStream(byteArrayOf(0, 0, 0, 4, 1, 2)))
        }
    }

    @Test
    fun rejectsZeroAndOversizedFrames() {
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.readFrame(ByteArrayInputStream(byteArrayOf(0, 0, 0, 0)))
        }
        val tooLarge = SocketFrameCodec.MAX_FRAME_BYTES + 1
        val header = byteArrayOf(
            (tooLarge ushr 24).toByte(),
            (tooLarge ushr 16).toByte(),
            (tooLarge ushr 8).toByte(),
            tooLarge.toByte()
        )
        assertThrows(IllegalArgumentException::class.java) {
            SocketFrameCodec.readFrame(ByteArrayInputStream(header))
        }
    }
}
