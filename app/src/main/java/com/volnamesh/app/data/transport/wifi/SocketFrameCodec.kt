package com.volnamesh.app.data.transport.wifi

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bounded length-prefixed stream framing for a Wi-Fi Direct TCP socket.
 * Length is validated before allocating the payload buffer.
 */
object SocketFrameCodec {
    const val MAX_FRAME_BYTES = 300 * 1024
    private const val HEADER_BYTES = Int.SIZE_BYTES

    fun encodeFrame(payload: ByteArray): ByteArray {
        validatePayloadSize(payload.size)
        return ByteBuffer.allocate(HEADER_BYTES + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(payload.size)
            .put(payload)
            .array()
    }

    fun decodeFrame(encoded: ByteArray): ByteArray {
        require(encoded.size >= HEADER_BYTES) { "Truncated socket frame header" }
        val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        val length = buffer.int
        validatePayloadSize(length)
        require(buffer.remaining() == length) { "Socket frame length mismatch or trailing data" }
        return ByteArray(length).also(buffer::get)
    }

    @Throws(IOException::class)
    fun writeFrame(output: DataOutputStream, payload: ByteArray) {
        validatePayloadSize(payload.size)
        output.writeInt(payload.size)
        output.write(payload)
        output.flush()
    }

    @Throws(IOException::class)
    fun readFrame(input: DataInputStream): ByteArray {
        val length = try {
            input.readInt()
        } catch (e: EOFException) {
            throw e
        }
        validatePayloadSize(length)
        return ByteArray(length).also(input::readFully)
    }

    private fun validatePayloadSize(length: Int) {
        require(length in 1..MAX_FRAME_BYTES) {
            "Socket frame length must be between 1 and $MAX_FRAME_BYTES bytes"
        }
    }
}
