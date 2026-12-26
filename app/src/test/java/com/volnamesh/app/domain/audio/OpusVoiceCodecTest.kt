package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class OpusVoiceCodecTest {
    @Test
    fun encodesAndDecodesTwentyMillisecondHdVoiceFrame() {
        val input = ShortArray(OpusVoiceCodec.SAMPLES_PER_FRAME) { index ->
            (sin(2.0 * PI * 440.0 * index / OpusVoiceCodec.SAMPLE_RATE_HZ) * 12_000.0).toInt().toShort()
        }
        val encoder = OpusVoiceCodec.createEncoder()
        val decoder = OpusVoiceCodec.createDecoder()

        val packet = encoder.encode(input)
        val decoded = decoder.decode(packet)

        assertTrue(packet.isNotEmpty())
        assertTrue(packet.size <= OpusVoiceCodec.MAX_PACKET_BYTES)
        assertEquals(OpusVoiceCodec.SAMPLES_PER_FRAME, decoded.size)
    }

    @Test
    fun rejectsIncorrectPcmFrameSize() {
        val encoder = OpusVoiceCodec.createEncoder()
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            encoder.encode(ShortArray(320))
        }
    }

    @Test
    fun encoderAndDecoderSupportInBandFecRecovery() {
        val input = ShortArray(OpusVoiceCodec.SAMPLES_PER_FRAME) { index ->
            (sin(2.0 * PI * 330.0 * index / OpusVoiceCodec.SAMPLE_RATE_HZ) * 10_000.0).toInt().toShort()
        }
        val encoder = OpusVoiceCodec.createEncoder()
        encoder.configure(AdaptiveVoiceController.Profile.BALANCED)
        val decoder = OpusVoiceCodec.createDecoder()

        val firstPacket = encoder.encode(input)
        val nextPacket = encoder.encode(input)
        decoder.decode(firstPacket)
        val recovered = decoder.decodeFec(nextPacket)
        val nextDecoded = decoder.decode(nextPacket)

        assertEquals(OpusVoiceCodec.SAMPLES_PER_FRAME, recovered.size)
        assertEquals(OpusVoiceCodec.SAMPLES_PER_FRAME, nextDecoded.size)
    }

    @Test
    fun decoderCanConcealALostFrame() {
        val encoder = OpusVoiceCodec.createEncoder()
        val decoder = OpusVoiceCodec.createDecoder()
        decoder.decode(encoder.encode(ShortArray(OpusVoiceCodec.SAMPLES_PER_FRAME)))

        val concealed = decoder.concealLostFrame()
        assertEquals(OpusVoiceCodec.SAMPLES_PER_FRAME, concealed.size)
    }
}
