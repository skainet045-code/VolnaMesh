package com.volnamesh.app.audio

/**
 * IMA ADPCM mono codec. The first 4 bytes contain the initial predictor (little-endian),
 * step-table index and reserved byte; following samples are packed low-nibble first.
 * No native library or network dependency is required.
 */
object VoiceCodec {
    const val SAMPLE_RATE_8_KHZ = 8_000
    const val SAMPLE_RATE_16_KHZ = 16_000
    private const val HEADER_BYTES = 4
    private const val MAX_SAMPLES_PER_FRAME = 16_000

    private val stepTable = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
        34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
        157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544,
        598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707,
        1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871,
        5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635,
        13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )
    private val indexTable = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    fun encode(pcm: ShortArray): ByteArray {
        require(pcm.isNotEmpty()) { "PCM frame must not be empty" }
        require(pcm.size <= MAX_SAMPLES_PER_FRAME) { "PCM frame is too large" }
        var predictor = pcm[0].toInt()
        var index = 0
        val output = ByteArray(HEADER_BYTES + (pcm.size - 1 + 1) / 2)
        output[0] = predictor.toByte()
        output[1] = (predictor shr 8).toByte()
        output[2] = index.toByte()
        output[3] = 0

        var outputIndex = HEADER_BYTES
        var lowNibble: Int? = null
        for (sampleIndex in 1 until pcm.size) {
            val encoded = encodeSample(pcm[sampleIndex].toInt(), predictor, index)
            predictor = encoded.predictor
            index = encoded.index
            val nibble = encoded.code and 0x0f
            if (lowNibble == null) {
                lowNibble = nibble
            } else {
                output[outputIndex++] = (lowNibble or (nibble shl 4)).toByte()
                lowNibble = null
            }
        }
        if (lowNibble != null) output[outputIndex] = lowNibble.toByte()
        return output
    }

    fun decode(encoded: ByteArray, sampleCount: Int): ShortArray {
        require(sampleCount in 1..MAX_SAMPLES_PER_FRAME) { "Invalid PCM sample count" }
        val expectedBytes = HEADER_BYTES + (sampleCount - 1 + 1) / 2
        require(encoded.size == expectedBytes) { "ADPCM frame length does not match sample count" }
        var predictor = (encoded[0].toInt() and 0xff) or (encoded[1].toInt() shl 8)
        if (predictor >= 0x8000) predictor -= 0x10000
        var index = encoded[2].toInt() and 0xff
        require(index in 0..88) { "Invalid IMA ADPCM step index" }
        require(encoded[3].toInt() == 0) { "Unsupported ADPCM header flags" }

        val output = ShortArray(sampleCount)
        output[0] = predictor.toShort()
        for (sampleIndex in 1 until sampleCount) {
            val packed = encoded[HEADER_BYTES + (sampleIndex - 1) / 2].toInt() and 0xff
            val nibble = if ((sampleIndex - 1) % 2 == 0) packed and 0x0f else packed ushr 4
            val decoded = decodeSample(nibble, predictor, index)
            predictor = decoded.predictor
            index = decoded.index
            output[sampleIndex] = predictor.toShort()
        }
        return output
    }

    private data class State(val predictor: Int, val index: Int, val code: Int)

    private fun encodeSample(sample: Int, predictor: Int, index: Int): State {
        val step = stepTable[index]
        var diff = sample - predictor
        var code = 0
        if (diff < 0) {
            code = 8
            diff = -diff
        }
        var delta = step shr 3
        if (diff >= step) {
            code = code or 4
            diff -= step
            delta += step
        }
        if (diff >= step shr 1) {
            code = code or 2
            diff -= step shr 1
            delta += step shr 1
        }
        if (diff >= step shr 2) {
            code = code or 1
            delta += step shr 2
        }
        val nextPredictor = (predictor + if ((code and 8) != 0) -delta else delta)
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        val nextIndex = (index + indexTable[code and 7]).coerceIn(0, 88)
        return State(nextPredictor, nextIndex, code)
    }

    private fun decodeSample(code: Int, predictor: Int, index: Int): State {
        val step = stepTable[index]
        var delta = step shr 3
        if ((code and 4) != 0) delta += step
        if ((code and 2) != 0) delta += step shr 1
        if ((code and 1) != 0) delta += step shr 2
        val nextPredictor = (predictor + if ((code and 8) != 0) -delta else delta)
            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        val nextIndex = (index + indexTable[code and 7]).coerceIn(0, 88)
        return State(nextPredictor, nextIndex, code)
    }
}
