package com.volnamesh.app.domain.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VoiceFrameV3CodecTest {
    @Test
    fun roundTripsOpusFrameMetadataAndPayload() {
        val frame = VoiceFrameV3(
            sessionId = 123L,
            sequenceNumber = 9L,
            codec = VoiceCodecId.OPUS,
            sampleRateHz = 48_000,
            sampleCount = 960,
            encodedAudio = byteArrayOf(1, 2, 3, 4)
        )

        val decoded = VoiceFrameV3Codec.decode(VoiceFrameV3Codec.encode(frame))
        assertEquals(frame.sessionId, decoded.sessionId)
        assertEquals(frame.sequenceNumber, decoded.sequenceNumber)
        assertEquals(frame.codec, decoded.codec)
        assertEquals(frame.sampleRateHz, decoded.sampleRateHz)
        assertEquals(frame.sampleCount, decoded.sampleCount)
        assertArrayEquals(frame.encodedAudio, decoded.encodedAudio)
    }

    @Test
    fun roundTripsLegacyAdpcmInsideV3Envelope() {
        val frame = VoiceFrameV3(
            sessionId = 5L,
            sequenceNumber = 2L,
            codec = VoiceCodecId.IMA_ADPCM,
            sampleRateHz = 8_000,
            sampleCount = 320,
            encodedAudio = ByteArray(169) { it.toByte() }
        )
        assertEquals(frame.codec, VoiceFrameV3Codec.decode(VoiceFrameV3Codec.encode(frame)).codec)
    }

    @Test
    fun rejectsOpusFrameWithNonHdSampleRate() {
        val frame = VoiceFrameV3(1, 1, VoiceCodecId.OPUS, 16_000, 320, byteArrayOf(1))
        assertThrows(IllegalArgumentException::class.java) {
            VoiceFrameV3Codec.encode(frame)
        }
    }

    @Test
    fun rejectsUnknownCodecIdentifier() {
        val valid = VoiceFrameV3Codec.encode(
            VoiceFrameV3(1, 1, VoiceCodecId.IMA_ADPCM, 8_000, 2, byteArrayOf(1))
        )
        valid[24] = 99
        assertThrows(IllegalArgumentException::class.java) {
            VoiceFrameV3Codec.decode(valid)
        }
    }
}
