package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class VoiceFrame(
    val sessionId: Long,
    val sequenceNumber: Long,
    val sampleRateHz: Int,
    val sampleCount: Int,
    val encodedAudio: ByteArray
)

/** Strict binary wrapper around one IMA ADPCM voice frame. */
object VoiceFrameCodec {
    const val HEADER_BYTES = 30
    const val MAX_ENCODED_AUDIO_BYTES = 8 * 1024

    private const val MAGIC = 0x564d5632 // "VMV2" (session-aware frame header)
    private const val MIN_SAMPLE_RATE = 8_000
    private const val MAX_SAMPLE_RATE = 16_000

    fun encode(frame: VoiceFrame): ByteArray {
        validate(frame)
        return ByteBuffer.allocate(HEADER_BYTES + frame.encodedAudio.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .putLong(frame.sessionId)
            .putLong(frame.sequenceNumber)
            .putInt(frame.sampleRateHz)
            .putShort(frame.sampleCount.toShort())
            .putInt(frame.encodedAudio.size)
            .put(frame.encodedAudio)
            .array()
    }

    fun decode(bytes: ByteArray): VoiceFrame {
        require(bytes.size >= HEADER_BYTES + 1) { "Truncated voice frame" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == MAGIC) { "Invalid voice frame magic" }

        val sessionId = buffer.long
        val sequenceNumber = buffer.long
        val sampleRateHz = buffer.int
        val sampleCount = buffer.short.toInt() and 0xffff
        val audioLength = buffer.int

        require(audioLength in 1..MAX_ENCODED_AUDIO_BYTES) { "Invalid voice payload length" }
        require(buffer.remaining() == audioLength) { "Voice frame length mismatch or trailing bytes" }

        val audio = ByteArray(audioLength).also(buffer::get)
        val frame = VoiceFrame(sessionId, sequenceNumber, sampleRateHz, sampleCount, audio)
        validate(frame)
        return frame
    }

    private fun validate(frame: VoiceFrame) {
        require(frame.sessionId >= 0) { "Voice session ID must be non-negative" }
        require(frame.sequenceNumber >= 0) { "Voice sequence number must be non-negative" }
        require(frame.sampleRateHz == MIN_SAMPLE_RATE || frame.sampleRateHz == MAX_SAMPLE_RATE) {
            "Voice sample rate must be 8000 or 16000 Hz"
        }
        require(frame.sampleCount in 1..VoiceCodec.MAX_PCM_SAMPLES) {
            "Invalid voice sample count"
        }
        require(frame.encodedAudio.size in 1..MAX_ENCODED_AUDIO_BYTES) {
            "Invalid encoded voice payload size"
        }
    }
}
