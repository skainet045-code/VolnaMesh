package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class VoiceCodecId(val wireValue: Int) {
    IMA_ADPCM(1),
    OPUS(2);

    companion object {
        fun fromWireValue(value: Int): VoiceCodecId =
            entries.firstOrNull { it.wireValue == value }
                ?: throw IllegalArgumentException("Unsupported voice codec: $value")
    }
}

data class VoiceFrameV3(
    val sessionId: Long,
    val sequenceNumber: Long,
    val codec: VoiceCodecId,
    val sampleRateHz: Int,
    val sampleCount: Int,
    val encodedAudio: ByteArray
)

/**
 * Version 3 voice frame envelope. Version 2 remains unchanged and is still used
 * by legacy peers. V3 carries an explicit codec identifier so ADPCM and Opus
 * payloads can never be confused by a receiver.
 */
object VoiceFrameV3Codec {
    const val HEADER_BYTES = 31
    const val MAX_ENCODED_AUDIO_BYTES = 8 * 1024

    private const val MAGIC = 0x564d5633 // "VMV3"

    fun encode(frame: VoiceFrameV3): ByteArray {
        validate(frame)
        return ByteBuffer.allocate(HEADER_BYTES + frame.encodedAudio.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .putLong(frame.sessionId)
            .putLong(frame.sequenceNumber)
            .putInt(frame.sampleRateHz)
            .put(frame.codec.wireValue.toByte())
            .putShort(frame.sampleCount.toShort())
            .putInt(frame.encodedAudio.size)
            .put(frame.encodedAudio)
            .array()
    }

    fun decode(bytes: ByteArray): VoiceFrameV3 {
        require(bytes.size >= HEADER_BYTES + 1) { "Truncated V3 voice frame" }
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(input.int == MAGIC) { "Invalid V3 voice frame magic" }

        val sessionId = input.long
        val sequenceNumber = input.long
        val sampleRateHz = input.int
        val codec = VoiceCodecId.fromWireValue(input.get().toInt() and 0xff)
        val sampleCount = input.short.toInt() and 0xffff
        val audioLength = input.int

        require(audioLength in 1..MAX_ENCODED_AUDIO_BYTES) { "Invalid V3 audio payload length" }
        require(input.remaining() == audioLength) { "V3 voice frame length mismatch" }
        val audio = ByteArray(audioLength).also(input::get)
        return VoiceFrameV3(sessionId, sequenceNumber, codec, sampleRateHz, sampleCount, audio)
            .also(::validate)
    }

    private fun validate(frame: VoiceFrameV3) {
        require(frame.sessionId >= 0) { "Voice session ID must be non-negative" }
        require(frame.sequenceNumber >= 0) { "Voice sequence number must be non-negative" }
        require(frame.encodedAudio.size in 1..MAX_ENCODED_AUDIO_BYTES) {
            "Invalid encoded voice payload size"
        }
        when (frame.codec) {
            VoiceCodecId.IMA_ADPCM -> {
                require(frame.sampleRateHz == 8_000 || frame.sampleRateHz == 16_000) {
                    "ADPCM voice rate must be 8000 or 16000 Hz"
                }
                require(frame.sampleCount in 1..VoiceCodec.MAX_PCM_SAMPLES) {
                    "Invalid ADPCM sample count"
                }
            }
            VoiceCodecId.OPUS -> {
                require(frame.sampleRateHz == OpusVoiceCodec.SAMPLE_RATE_HZ) {
                    "HD Opus voice rate must be 48000 Hz"
                }
                require(frame.sampleCount == OpusVoiceCodec.SAMPLES_PER_FRAME) {
                    "HD Opus frame must contain exactly 20 ms of audio"
                }
                require(frame.encodedAudio.size <= OpusVoiceCodec.MAX_PACKET_BYTES) {
                    "Opus packet exceeds the maximum packet size"
                }
            }
        }
    }
}
