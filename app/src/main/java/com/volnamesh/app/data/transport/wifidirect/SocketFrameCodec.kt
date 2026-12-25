package com.volnamesh.app.data.transport.wifidirect

import com.volnamesh.app.domain.mesh.PacketFragmenter
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer

/** Four-byte big-endian length prefix with strict bounds for TCP and RFCOMM streams. */
object SocketFrameCodec {
    const val MAX_FRAME_BYTES = PacketFragmenter.MAX_PACKET_BYTES

    fun encode(payload: ByteArray): ByteArray {
        require(payload.isNotEmpty() && payload.size <= MAX_FRAME_BYTES)
        return ByteBuffer.allocate(Int.SIZE_BYTES + payload.size)
            .putInt(payload.size)
            .put(payload)
            .array()
    }

    /** Returns null only on clean EOF before a new frame begins. */
    fun readFrame(input: InputStream): ByteArray? {
        val first = input.read()
        if (first < 0) return null
        val header = ByteArray(Int.SIZE_BYTES)
        header[0] = first.toByte()
        try {
            readFully(input, header, 1, Int.SIZE_BYTES - 1)
            val length = ByteBuffer.wrap(header).int
            require(length in 1..MAX_FRAME_BYTES) { "Invalid socket frame length" }
            val payload = ByteArray(length)
            readFully(input, payload, 0, length)
            return payload
        } catch (e: EOFException) {
            throw IllegalArgumentException("Truncated socket frame", e)
        }
    }

    private fun readFully(input: InputStream, target: ByteArray, offset: Int, length: Int) {
        var received = 0
        while (received < length) {
            val count = input.read(target, offset + received, length - received)
            if (count < 0) throw EOFException("Unexpected end of socket frame")
            if (count > 0) received += count
        }
    }
}
