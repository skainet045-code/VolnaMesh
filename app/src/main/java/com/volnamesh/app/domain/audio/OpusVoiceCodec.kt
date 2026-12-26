package com.volnamesh.app.domain.audio

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder

/**
 * Stateful low-latency Opus codec for mono HD voice.
 *
 * One encoder/decoder instance must be kept for the lifetime of a voice stream.
 * Frames are 20 ms at 48 kHz (960 PCM16 samples). This class deliberately does
 * not replace the legacy ADPCM codec; wire-format negotiation is a separate step.
 */
object OpusVoiceCodec {
    const val SAMPLE_RATE_HZ = 48_000
    const val CHANNELS = 1
    const val FRAME_DURATION_MS = 20
    const val SAMPLES_PER_FRAME = SAMPLE_RATE_HZ * FRAME_DURATION_MS / 1_000
    const val MAX_PACKET_BYTES = 1_275

    fun createEncoder(): Encoder = Encoder()
    fun createDecoder(): Decoder = Decoder()

    class Encoder internal constructor() {
        private val delegate = OpusEncoder(
            SAMPLE_RATE_HZ,
            CHANNELS,
            OpusApplication.OPUS_APPLICATION_VOIP
        )

        init {
            configure(AdaptiveVoiceController.Profile.HD)
        }

        /** Applies bitrate and in-band FEC settings to subsequent frames. */
        fun configure(profile: AdaptiveVoiceController.Profile) {
            delegate.setBitrate(profile.bitrateBps)
            delegate.setUseInbandFEC(profile.fec)
            delegate.setPacketLossPercent(profile.expectedLossPercent)
        }

        fun encode(pcm: ShortArray): ByteArray {
            require(pcm.size == SAMPLES_PER_FRAME) {
                "Opus HD frames must contain exactly $SAMPLES_PER_FRAME samples"
            }
            val output = ByteArray(MAX_PACKET_BYTES)
            val length = delegate.encode(
                pcm,
                0,
                SAMPLES_PER_FRAME,
                output,
                0,
                output.size
            )
            require(length in 1..output.size) { "Opus encoder returned an invalid packet length" }
            return output.copyOf(length)
        }
    }

    class Decoder internal constructor() {
        private val delegate = OpusDecoder(SAMPLE_RATE_HZ, CHANNELS)

        fun decode(packet: ByteArray): ShortArray {
            require(packet.isNotEmpty() && packet.size <= MAX_PACKET_BYTES) {
                "Invalid Opus packet size"
            }
            val output = ShortArray(SAMPLES_PER_FRAME)
            val decodedSamples = delegate.decode(
                packet,
                0,
                packet.size,
                output,
                0,
                SAMPLES_PER_FRAME,
                false
            )
            require(decodedSamples == SAMPLES_PER_FRAME) {
                "Unexpected Opus frame duration: $decodedSamples samples"
            }
            return output
        }

        /**
         * Reconstructs the immediately preceding lost frame from the next packet's
         * in-band FEC data. Call this before decoding that same packet normally.
         */
        fun decodeFec(packet: ByteArray): ShortArray {
            require(packet.isNotEmpty() && packet.size <= MAX_PACKET_BYTES) {
                "Invalid Opus FEC packet size"
            }
            val output = ShortArray(SAMPLES_PER_FRAME)
            val decodedSamples = delegate.decode(
                packet,
                0,
                packet.size,
                output,
                0,
                SAMPLES_PER_FRAME,
                true
            )
            require(decodedSamples == SAMPLES_PER_FRAME) {
                "Unexpected Opus FEC frame duration: $decodedSamples samples"
            }
            return output
        }

        /** Conceals one lost 20 ms packet using Opus packet-loss concealment. */
        fun concealLostFrame(): ShortArray {
            val output = ShortArray(SAMPLES_PER_FRAME)
            val decodedSamples = delegate.decode(
                null,
                0,
                0,
                output,
                0,
                SAMPLES_PER_FRAME,
                false
            )
            require(decodedSamples == SAMPLES_PER_FRAME) {
                "Opus PLC returned an unexpected frame duration: $decodedSamples samples"
            }
            return output
        }
    }
}
