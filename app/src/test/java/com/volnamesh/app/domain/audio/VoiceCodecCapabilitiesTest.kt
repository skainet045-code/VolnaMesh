package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VoiceCodecCapabilitiesTest {
    @Test
    fun capabilityPayloadRoundTrips() {
        val value = VoiceCodecCapabilities(supportsAdpcm = true, supportsOpus48Khz = true)
        assertEquals(value, VoiceCodecCapabilityCodec.decode(VoiceCodecCapabilityCodec.encode(value)))
    }

    @Test
    fun unknownPeersForceLegacyAdpcm() {
        assertEquals(
            VoiceCodecId.IMA_ADPCM,
            VoiceCodecNegotiator.selectForBroadcast(
                activePeers = listOf(VoiceCodecCapabilities(true, true)),
                activePeerSetIsComplete = false
            )
        )
    }

    @Test
    fun everyKnownPeerMustSupportOpusForBroadcastHd() {
        val peers = listOf(
            VoiceCodecCapabilities(true, true),
            VoiceCodecCapabilities(supportsAdpcm = true, supportsOpus48Khz = false)
        )
        assertEquals(
            VoiceCodecId.IMA_ADPCM,
            VoiceCodecNegotiator.selectForBroadcast(peers, activePeerSetIsComplete = true)
        )
        assertEquals(
            VoiceCodecId.OPUS,
            VoiceCodecNegotiator.selectForBroadcast(
                listOf(VoiceCodecCapabilities(true, true)),
                activePeerSetIsComplete = true
            )
        )
    }

    @Test
    fun rejectsUnknownCapabilityFlags() {
        val invalid = VoiceCodecCapabilityCodec.encode(VoiceCodecCapabilities(true, false))
        invalid[5] = 0x04
        assertThrows(IllegalArgumentException::class.java) {
            VoiceCodecCapabilityCodec.decode(invalid)
        }
    }
}
