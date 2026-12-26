package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class VoiceCodecTest {
    @Test
    fun adpcmCompressesPcmAndPreservesSampleCount() {
        val pcm = sineWave(sampleCount = 320)
        val encoded = VoiceCodec.encode(pcm)
        val decoded = VoiceCodec.decode(encoded)

        assertEquals(pcm.size, decoded.size)
        assertTrue("4-bit encoding should use less than half of PCM byte size",
            encoded.size < pcm.size)
        assertTrue(encoded.size <= VoiceCodec.HEADER_BYTES + (pcm.size - 1 + 1) / 2)
    }

    @Test
    fun reconstructionHasBoundedErrorForVoiceSignal() {
        val pcm = sineWave(sampleCount = 3_200)
        val decoded = VoiceCodec.decode(VoiceCodec.encode(pcm))
        var squaredError = 0.0
        var maxError = 0

        for (i in pcm.indices) {
            val error = abs(pcm[i].toInt() - decoded[i].toInt())
            squaredError += error.toDouble() * error
            maxError = maxOf(maxError, error)
        }

        val meanSquaredError = squaredError / pcm.size
        assertTrue("MSE=$meanSquaredError", meanSquaredError < 20_000_000.0)
        assertTrue("maximum error=$maxError", maxError < 12_000)
    }

    @Test
    fun supportsOddSampleCountAndSingleSampleFrames() {
        val odd = shortArrayOf(-32_000, -15_000, -1, 0, 1, 15_000, 32_000)
        assertEquals(odd.size, VoiceCodec.decode(VoiceCodec.encode(odd)).size)

        val one = shortArrayOf(12_345)
        assertEquals(one.toList(), VoiceCodec.decode(VoiceCodec.encode(one)).toList())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedEncoding() {
        VoiceCodec.decode(byteArrayOf(0x56, 0x41, 0x44, 0x31))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyPcmInput() {
        VoiceCodec.encode(shortArrayOf())
    }

    private fun sineWave(sampleCount: Int): ShortArray =
        ShortArray(sampleCount) { index ->
            (sin(2.0 * PI * 440.0 * index / 8_000.0) * 18_000.0).toInt().toShort()
        }
}
