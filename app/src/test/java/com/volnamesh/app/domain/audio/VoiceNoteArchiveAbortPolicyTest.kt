package com.volnamesh.app.domain.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceNoteArchiveAbortPolicyTest {
    private val policy = VoiceNoteArchiveAbortPolicy()
    private val senderId = "0123456789abcdef"

    @Test
    fun preservesCompleteArchiveWhenDelayedAbortArrives() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(42L, 8_000, 1_000L)),
            VoiceFrameCodec.encode(frame(42L, 0L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(42L, 1, 125L))
        )

        assertFalse(policy.shouldDeleteArchive(senderId, 7, payloads, 2_000L))
    }

    @Test
    fun preservesOldCompleteArchiveWhenDelayedAbortArrives() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(43L, 8_000, 1_000L)),
            VoiceFrameCodec.encode(frame(43L, 0L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(43L, 1, 125L))
        )

        assertFalse(policy.shouldDeleteArchive(senderId, 7, payloads, 200_000L))
    }

    @Test
    fun deletesIncompleteArchive() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(5L, 16_000, 1_000L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(5L, 2, 200L)),
            VoiceFrameCodec.encode(frame(5L, 0L))
        )

        assertTrue(policy.shouldDeleteArchive(senderId, 1, payloads, 2_000L))
    }

    @Test
    fun deletesArchiveContainingOnlyStartedSignal() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(9L, 8_000, 1_000L))
        )

        assertTrue(policy.shouldDeleteArchive(senderId, 1, payloads, 2_000L))
    }

    @Test
    fun deletesCorruptOrExpiredIncompleteArchive() {
        val corrupt = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(10L, 8_000, 1_000L)),
            byteArrayOf(0x56, 0x4d, 0x56, 0x32, 0x01)
        )
        val expired = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(11L, 8_000, 1_000L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(11L, 2, 250L)),
            VoiceFrameCodec.encode(frame(11L, 0L))
        )

        assertTrue(policy.shouldDeleteArchive(senderId, 1, corrupt, 2_000L))
        assertTrue(policy.shouldDeleteArchive(senderId, 1, expired, 200_000L))
    }

    @Test
    fun deletesArchiveWithAbortControlSignal() {
        val payloads = listOf(
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Started(12L, 8_000, 1_000L)),
            VoiceFrameCodec.encode(frame(12L, 0L)),
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Aborted(12L, 1))
        )

        assertTrue(policy.shouldDeleteArchive(senderId, 1, payloads, 2_000L))
    }

    private fun frame(sessionId: Long, sequence: Long) = VoiceFrame(
        sessionId = sessionId,
        sequenceNumber = sequence,
        sampleRateHz = 8_000,
        sampleCount = 1,
        encodedAudio = byteArrayOf(0x01)
    )
}
