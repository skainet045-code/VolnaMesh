package com.volnamesh.app.audio

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceCodecTest {
    @Test
    fun roundTripPreservesSampleCountAndSignalShape() {
        val pcm = ShortArray(3_200) { index ->
            (sin(2.0 * PI * 440.0 * index / 16_000.0) * 12_000.0).toInt().toShort()
        }
        val encoded = VoiceCodec.encode(pcm)
        val decoded = VoiceCodec.decode(encoded, pcm.size)

        assertEquals(pcm.size, decoded.size)
        assertEquals(VoiceCodec.encode(pcm).size, encoded.size)
        assertTrue(encoded.size < pcm.size * 2)
        var absoluteError = 0L
        for (i in pcm.indices) {
            absoluteError += kotlin.math.abs(pcm[i].toInt() - decoded[i].toInt())
        }
        val meanAbsoluteError = absoluteError.toDouble() / pcm.size
        assertTrue("IMA ADPCM mean error too high: $meanAbsoluteError", meanAbsoluteError < 2_500.0)
    }

    @Test
    fun supportsSingleSampleAndSilence() {
        val one = shortArrayOf(-12_345)
        assertArrayEquals(one, VoiceCodec.decode(VoiceCodec.encode(one), 1))

        val silence = ShortArray(1_600)
        val decoded = VoiceCodec.decode(VoiceCodec.encode(silence), silence.size)
        assertEquals(silence.size, decoded.size)
        assertTrue(decoded.all { it.toInt() == 0 })
    }

    @Test
    fun rejectsInvalidLengthsAndHeader() {
        assertThrows(IllegalArgumentException::class.java) { VoiceCodec.encode(shortArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { VoiceCodec.decode(byteArrayOf(), 1) }
        val valid = VoiceCodec.encode(shortArrayOf(1, 2, 3))
        valid[2] = 100
        assertThrows(IllegalArgumentException::class.java) { VoiceCodec.decode(valid, 3) }
    }
}
