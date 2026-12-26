package com.volnamesh.app.domain.audio

import org.junit.Assert.*
import org.junit.Test

class VoiceNoteReceiverTest {
    @Test
    fun assemblesControlAndAudioPacketsInAnyOrderAndEmitsOnlyOnce() {
        val receiver = VoiceNoteReceiver()
        val finished = signal(VoiceNoteSignal.Finished(44, 2, 400))
        val frame1 = frame(44, 1)
        val started = signal(VoiceNoteSignal.Started(44, 8_000, 1_000))
        val frame0 = frame(44, 0)

        assertNull(receiver.accept("peer", 7, finished, 1))
        assertNull(receiver.accept("peer", 7, frame1, 2))
        assertNull(receiver.accept("peer", 7, started, 3))

        val complete = receiver.accept("peer", 7, frame0, 4)
        assertNotNull(complete)
        assertTrue(complete!!.isComplete)
        assertEquals(listOf(0L, 1L), complete.frames.map { it.sequenceNumber })
        assertEquals(0, receiver.pendingSessionCount())

        assertNull(receiver.accept("peer", 7, finished, 5))
        assertNull(receiver.accept("peer", 7, frame0, 6))
        assertEquals(0, receiver.pendingSessionCount())
    }

    @Test
    fun abortRemovesPendingSessionAndMalformedPacketsAreIgnored() {
        val receiver = VoiceNoteReceiver()
        assertNull(receiver.accept("peer", 2, signal(VoiceNoteSignal.Started(9, 8_000, 1)), 1))
        assertEquals(1, receiver.pendingSessionCount())

        assertNull(receiver.accept("peer", 2, signal(VoiceNoteSignal.Aborted(9, 2)), 2))
        assertEquals(0, receiver.pendingSessionCount())
        assertNull(receiver.accept("peer", 2, byteArrayOf(1, 2, 3, 4), 3))
        assertNull(receiver.accept("peer", 2, byteArrayOf(0x56, 0x4d, 0x4e, 0x31), 4))
    }

    @Test
    fun sessionsAreIsolatedBySenderAndChannel() {
        val receiver = VoiceNoteReceiver()
        receiver.accept("peer-a", 1, signal(VoiceNoteSignal.Started(5, 8_000, 1)), 1)
        receiver.accept("peer-b", 1, signal(VoiceNoteSignal.Started(5, 8_000, 1)), 2)
        receiver.accept("peer-a", 2, signal(VoiceNoteSignal.Started(5, 8_000, 1)), 3)
        assertEquals(3, receiver.pendingSessionCount())
    }

    private fun signal(value: VoiceNoteSignal): ByteArray = VoiceNoteSignalCodec.encode(value)

    private fun frame(session: Long, sequence: Long): ByteArray = VoiceFrameCodec.encode(
        VoiceFrame(
            sessionId = session,
            sequenceNumber = sequence,
            sampleRateHz = 8_000,
            sampleCount = 1_600,
            encodedAudio = byteArrayOf(1, 2, 3, 4)
        )
    )
}
