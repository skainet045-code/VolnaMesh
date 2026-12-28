package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class VoiceControlProtocolTest {
    private val request = VoiceControlMessage(
        type = VoiceControlType.CAPABILITY_REQUEST,
        channelId = 7,
        sessionId = 123456L,
        issuedAtEpochMillis = 1_000L,
        expiresAtEpochMillis = 31_000L,
        supportsAdpcm = true,
        supportsOpus48Khz = true
    )

    @Test
    fun capabilityRequestRoundTripsWithBoundedExpiry() {
        val decoded = VoiceControlMessageCodec.decode(VoiceControlMessageCodec.encode(request))
        assertEquals(request, decoded)
        assertTrue(decoded.isValidAt(1_000L))
        assertTrue(decoded.isValidAt(31_000L))
        assertFalse(decoded.isValidAt(31_001L))
    }

    @Test
    fun rejectsMalformedPayloadAndUnknownReservedBits() {
        val encoded = VoiceControlMessageCodec.encode(request)
        assertThrows(IllegalArgumentException::class.java) {
            VoiceControlMessageCodec.decode(encoded.copyOf(encoded.size - 1))
        }
        encoded[encoded.lastIndex] = 1
        assertThrows(IllegalArgumentException::class.java) {
            VoiceControlMessageCodec.decode(encoded)
        }
    }

    @Test
    fun rejectsExpiredOrOverlongMessages() {
        assertThrows(IllegalArgumentException::class.java) {
            request.copy(expiresAtEpochMillis = request.issuedAtEpochMillis + 60_001L)
        }
    }

    @Test
    fun qualityReportCarriesBoundedMetrics() {
        val report = VoiceControlMessage(
            type = VoiceControlType.QUALITY_REPORT,
            channelId = 7,
            sessionId = 123456L,
            issuedAtEpochMillis = 1_000L,
            expiresAtEpochMillis = 5_000L,
            supportsAdpcm = true,
            supportsOpus48Khz = true,
            lossPercent = 8,
            jitterMillis = 35,
            roundTripMillis = 120,
            fecRecoveries = 4,
            plcFrames = 2,
            decodeErrors = 1
        )
        assertEquals(report, VoiceControlMessageCodec.decode(VoiceControlMessageCodec.encode(report)))
    }

    @Test
    fun allIntendedPeersMustAcknowledgeForOpus() {
        val ledger = VoiceNegotiationLedger()
        ledger.begin(
            channelId = 7,
            sessionId = 123456L,
            intendedPeerIds = setOf("peer-a", "peer-b"),
            rosterIsComplete = true,
            expiresAtEpochMillis = 10_000L
        )
        val opus = VoiceCodecCapabilities(true, true)
        assertEquals(VoiceCodecId.IMA_ADPCM, ledger.selectedCodec(7, 2_000L))
        assertTrue(ledger.acknowledge("peer-a", 7, 123456L, 10_000L, opus, 2_000L))
        assertEquals(VoiceCodecId.IMA_ADPCM, ledger.selectedCodec(7, 2_000L))
        assertTrue(ledger.acknowledge("peer-b", 7, 123456L, 10_000L, opus, 2_000L))
        assertEquals(VoiceCodecId.OPUS, ledger.selectedCodec(7, 2_000L))
    }

    @Test
    fun unknownExpiredAndLegacyPeersNeverAuthorizeOpus() {
        val ledger = VoiceNegotiationLedger()
        ledger.begin(7, 123456L, setOf("peer-a"), true, 10_000L)
        val opus = VoiceCodecCapabilities(true, true)
        assertFalse(ledger.acknowledge("unknown", 7, 123456L, 10_000L, opus, 2_000L))
        assertFalse(ledger.acknowledge("peer-a", 8, 123456L, 10_000L, opus, 2_000L))
        assertTrue(ledger.acknowledge("peer-a", 7, 123456L, 10_000L, opus, 2_000L))
        assertEquals(VoiceCodecId.IMA_ADPCM, ledger.selectedCodec(7, 10_001L))

        ledger.begin(7, 123457L, setOf("peer-a"), true, 20_000L)
        assertTrue(
            ledger.acknowledge(
                "peer-a", 7, 123457L, 20_000L,
                VoiceCodecCapabilities(true, false), 11_000L
            )
        )
        assertEquals(VoiceCodecId.IMA_ADPCM, ledger.selectedCodec(7, 11_000L))
    }

    @Test
    fun incompleteOrEmptyRosterAlwaysFallsBackToAdpcm() {
        val ledger = VoiceNegotiationLedger()
        ledger.begin(7, 1L, setOf("peer-a"), false, 10_000L)
        assertTrue(ledger.acknowledge("peer-a", 7, 1L, 10_000L, VoiceCodecCapabilities(true, true), 1_000L))
        assertEquals(VoiceCodecId.IMA_ADPCM, ledger.selectedCodec(7, 1_000L))

        ledger.begin(7, 2L, emptySet(), true, 10_000L)
        assertEquals(VoiceCodecId.IMA_ADPCM, ledger.selectedCodec(7, 1_000L))
    }
}
