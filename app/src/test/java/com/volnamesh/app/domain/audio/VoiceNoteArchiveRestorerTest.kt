package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceNoteArchiveRestorerTest {
    private val restorer = VoiceNoteArchiveRestorer()

    @Test
    fun restoresCompleteSessionWhenPacketsAreOutOfOrder() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(42L, 8_000, 1_000L)),
            VoiceFrameCodec.encode(frame(42L, 1L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(42L, 2, 250L)),
            VoiceFrameCodec.encode(frame(42L, 0L))
        )

        val restored = restorer.restore("0123456789abcdef", 7, payloads, 2_000L)

        assertTrue(restored?.isComplete == true)
        assertEquals(42L, restored?.key?.sessionId)
        assertEquals(listOf(0L, 1L), restored?.frames?.map { it.sequenceNumber })
        assertEquals(250L, restored?.durationMillis)
    }

    @Test
    fun incompleteSessionIsNotPresentedAsRestored() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(5L, 16_000, 1_000L)),
            VoiceFrameCodec.encode(frame(5L, 0L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(5L, 2, 200L))
        )

        assertNull(restorer.restore("0123456789abcdef", 1, payloads, 2_000L))
    }

    @Test
    fun abortedSessionIsNotRestored() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(9L, 8_000, 1_000L)),
            VoiceFrameCodec.encode(frame(9L, 0L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Aborted(9L, 1))
        )

        assertNull(restorer.restore("0123456789abcdef", 1, payloads, 2_000L))
    }

    @Test
    fun ignoresMalformedPayloadAndRejectsMixedSessionIds() {
        val valid = listOf(
            byteArrayOf(1, 2, 3),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(10L, 8_000, 1_000L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(11L, 1, 100L))
        )

        assertNull(restorer.restore("0123456789abcdef", 1, valid, 2_000L))
    }

    private fun frame(sessionId: Long, sequence: Long) = VoiceFrame(
        sessionId = sessionId,
        sequenceNumber = sequence,
        sampleRateHz = 8_000,
        sampleCount = 1,
        encodedAudio = byteArrayOf(0x01)
    )
}
