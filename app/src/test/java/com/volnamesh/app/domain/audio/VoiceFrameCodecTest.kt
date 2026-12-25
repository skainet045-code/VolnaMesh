package com.volnamesh.app.domain.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VoiceFrameCodecTest {
    @Test
    fun frameRoundTripPreservesSequenceAndAudioMetadata() {
        val frame = VoiceFrame(
            sequenceNumber = 42,
            sampleRateHz = 8_000,
            sampleCount = 320,
            encodedAudio = ByteArray(169) { (it * 7).toByte() }
        )

        val decoded = VoiceFrameCodec.decode(VoiceFrameCodec.encode(frame))
        assertEquals(frame.sequenceNumber, decoded.sequenceNumber)
        assertEquals(frame.sampleRateHz, decoded.sampleRateHz)
        assertEquals(frame.sampleCount, decoded.sampleCount)
        assertArrayEquals(frame.encodedAudio, decoded.encodedAudio)
    }

    @Test
    fun acceptsBothSupportedVoiceSampleRates() {
        listOf(8_000, 16_000).forEach { rate ->
            val frame = VoiceFrame(1, rate, 160, byteArrayOf(1, 2, 3))
            assertEquals(rate, VoiceFrameCodec.decode(VoiceFrameCodec.encode(frame)).sampleRateHz)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedSampleRate() {
        VoiceFrameCodec.encode(VoiceFrame(0, 44_100, 10, byteArrayOf(1)))
    }

    @Test
    fun rejectsLengthMismatchAndTrailingBytes() {
        val valid = VoiceFrameCodec.encode(VoiceFrame(1, 8_000, 12, byteArrayOf(1, 2, 3)))
        assertThrows(IllegalArgumentException::class.java) {
            VoiceFrameCodec.decode(valid.copyOf(valid.size - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VoiceFrameCodec.decode(valid + byteArrayOf(0))
        }
    }
}
