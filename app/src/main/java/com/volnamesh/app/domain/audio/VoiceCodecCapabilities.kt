package com.volnamesh.app.domain.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class VoiceCodecCapabilities(
    val supportsAdpcm: Boolean,
    val supportsOpus48Khz: Boolean
) {
    init {
        require(supportsAdpcm || supportsOpus48Khz) {
            "A voice peer must advertise at least one supported codec"
        }
    }
}

/** Compact capability payload intended to travel encrypted as a Mesh CONTROL packet. */
object VoiceCodecCapabilityCodec {
    private const val MAGIC = 0x56434150 // "VCAP"
    private const val VERSION = 1
    const val ENCODED_BYTES = 6

    fun encode(capabilities: VoiceCodecCapabilities): ByteArray {
        val flags = (if (capabilities.supportsAdpcm) 1 else 0) or
            (if (capabilities.supportsOpus48Khz) 2 else 0)
        return ByteBuffer.allocate(ENCODED_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .put(VERSION.toByte())
            .put(flags.toByte())
            .array()
    }

    fun decode(bytes: ByteArray): VoiceCodecCapabilities {
        require(bytes.size == ENCODED_BYTES) { "Invalid voice capability payload size" }
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(input.int == MAGIC) { "Invalid voice capability magic" }
        require((input.get().toInt() and 0xff) == VERSION) { "Unsupported voice capability version" }
        val flags = input.get().toInt() and 0xff
        require(flags and 0xfc == 0) { "Unknown voice capability flags" }
        return VoiceCodecCapabilities(
            supportsAdpcm = flags and 1 != 0,
            supportsOpus48Khz = flags and 2 != 0
        )
    }
}

/**
 * Conservative broadcast selection: Opus is used only when the caller has a
 * complete view of active channel peers and every peer advertises Opus support.
 * Unknown peers always force the backwards-compatible ADPCM path.
 */
object VoiceCodecNegotiator {
    fun selectForBroadcast(
        activePeers: Collection<VoiceCodecCapabilities>,
        activePeerSetIsComplete: Boolean
    ): VoiceCodecId {
        if (!activePeerSetIsComplete || activePeers.isEmpty()) return VoiceCodecId.IMA_ADPCM
        return if (activePeers.all { it.supportsOpus48Khz }) {
            VoiceCodecId.OPUS
        } else {
            VoiceCodecId.IMA_ADPCM
        }
    }
}
