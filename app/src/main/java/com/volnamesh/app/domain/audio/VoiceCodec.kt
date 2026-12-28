package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Pure Kotlin IMA ADPCM codec (4-bit samples, mono PCM16).
 *
 * One predictor sample is stored losslessly, then subsequent samples are encoded
 * as packed 4-bit deltas. An encoded frame therefore uses roughly one quarter
 * of the input PCM byte count plus a small fixed header.
 */
object VoiceCodec {
    const val HEADER_BYTES = 9
    const val MAX_PCM_SAMPLES = 16_000

    private const val MAGIC = 0x56414431 // "VAD1"
    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
        34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
        157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
        724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499,
        2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630,
        9493, 10442, 11487, 12635, 13901, 15289, 16818, 18500, 20350, 22385, 24623,
        27086, 29794, 32767
    )
    private val INDEX_TABLE = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8
    )

    fun encode(pcmSamples: ShortArray): ByteArray {
        require(pcmSamples.isNotEmpty()) { "PCM frame must not be empty" }
        require(pcmSamples.size <= MAX_PCM_SAMPLES) { "PCM frame is too large" }

        val sampleCount = pcmSamples.size
        val payloadBytes = sampleCount / 2
        val output = ByteBuffer.allocate(HEADER_BYTES + payloadBytes)
            .order(ByteOrder.BIG_ENDIAN)

        output.putInt(MAGIC)
        output.putShort(sampleCount.toShort())
        output.putShort(pcmSamples[0])
        val initialStepIndex = chooseInitialStepIndex(pcmSamples)
        output.put(initialStepIndex.toByte())

        var predictor = pcmSamples[0].toInt()
        var stepIndex = initialStepIndex
        var pendingNibble = -1

        for (sampleIndex in 1 until sampleCount) {
            val encoded = encodeNibble(pcmSamples[sampleIndex].toInt(), predictor, stepIndex)
            predictor = encoded.predictor
            stepIndex = encoded.stepIndex

            if (pendingNibble < 0) {
                pendingNibble = encoded.code
            } else {
                output.put((pendingNibble or (encoded.code shl 4)).toByte())
                pendingNibble = -1
            }
        }

        // The upper nibble is zero for an odd number of delta samples.
        if (pendingNibble >= 0) output.put(pendingNibble.toByte())
        return output.array()
    }

    fun decode(encodedFrame: ByteArray): ShortArray {
        require(encodedFrame.size >= HEADER_BYTES) { "Truncated ADPCM header" }
        val input = ByteBuffer.wrap(encodedFrame).order(ByteOrder.BIG_ENDIAN)
        require(input.int == MAGIC) { "Invalid ADPCM frame magic" }

        val sampleCount = input.short.toInt() and 0xffff
        val initialPredictor = input.short.toInt()
        val initialStepIndex = input.get().toInt() and 0xff

        require(sampleCount in 1..MAX_PCM_SAMPLES) { "Invalid ADPCM sample count" }
        require(initialStepIndex in STEP_TABLE.indices) { "Invalid ADPCM step index" }
        require(input.remaining() == sampleCount / 2) { "ADPCM payload length mismatch" }

        val output = ShortArray(sampleCount)
        output[0] = initialPredictor.toShort()

        var predictor = initialPredictor
        var stepIndex = initialStepIndex
        var packed = 0

        for (sampleIndex in 1 until sampleCount) {
            if (sampleIndex % 2 == 1) {
                packed = input.get().toInt() and 0xff
            }
            val code = if (sampleIndex % 2 == 1) packed and 0x0f else (packed ushr 4) and 0x0f
            val decoded = decodeNibble(code, predictor, stepIndex)
            predictor = decoded.predictor
            stepIndex = decoded.stepIndex
            output[sampleIndex] = predictor.toShort()
        }
        return output
    }

    private fun chooseInitialStepIndex(samples: ShortArray): Int {
        if (samples.size < 2) return 0
        val firstDelta = abs(samples[1].toInt() - samples[0].toInt())
        if (firstDelta == 0) return 0
        val matchingIndex = STEP_TABLE.indexOfFirst { it >= firstDelta }
        return if (matchingIndex >= 0) matchingIndex else STEP_TABLE.lastIndex
    }

    private data class CodecState(val code: Int, val predictor: Int, val stepIndex: Int)

    private fun encodeNibble(sample: Int, predictor: Int, stepIndex: Int): CodecState {
        val step = STEP_TABLE[stepIndex]
        var difference = sample - predictor
        var code = 0
        if (difference < 0) {
            code = 8
            difference = abs(difference)
        }

        var delta = step shr 3
        if (difference >= step) {
            code = code or 4
            difference -= step
            delta += step
        }
        if (difference >= (step shr 1)) {
            code = code or 2
            difference -= step shr 1
            delta += step shr 1
        }
        if (difference >= (step shr 2)) {
            code = code or 1
            delta += step shr 2
        }

        val nextPredictor = clampPcm(
            if ((code and 8) != 0) predictor - delta else predictor + delta
        )
        val nextStepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(STEP_TABLE.indices)
        return CodecState(code, nextPredictor, nextStepIndex)
    }

    private fun decodeNibble(code: Int, predictor: Int, stepIndex: Int): CodecState {
        val step = STEP_TABLE[stepIndex]
        var delta = step shr 3
        if ((code and 4) != 0) delta += step
        if ((code and 2) != 0) delta += step shr 1
        if ((code and 1) != 0) delta += step shr 2

        val nextPredictor = clampPcm(
            if ((code and 8) != 0) predictor - delta else predictor + delta
        )
        val nextStepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(STEP_TABLE.indices)
        return CodecState(code, nextPredictor, nextStepIndex)
    }

    private fun clampPcm(value: Int): Int = value.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
}
