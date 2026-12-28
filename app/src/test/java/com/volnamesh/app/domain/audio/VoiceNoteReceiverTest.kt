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
    fun delayedFramesAndControlsCannotReopenAbortedSession() {
        val receiver = VoiceNoteReceiver()
        val started = signal(VoiceNoteSignal.Started(94, 8_000, 1_000))
        val finished = signal(VoiceNoteSignal.Finished(94, 2, 400))
        val aborted = signal(VoiceNoteSignal.Aborted(94, 2))

        assertNull(receiver.accept("peer", 7, started, 1))
        assertEquals(1, receiver.pendingSessionCount())
        assertNull(receiver.accept("peer", 7, aborted, 2))
        assertEquals(0, receiver.pendingSessionCount())

        // Late/replayed packets for the same session must remain ignored.
        assertNull(receiver.accept("peer", 7, frame(94, 0), 3))
        assertNull(receiver.accept("peer", 7, finished, 4))
        assertNull(receiver.accept("peer", 7, started, 5))
        assertNull(receiver.accept("peer", 7, frame(94, 1), 6))
        assertEquals(0, receiver.pendingSessionCount())
    }

    @Test
    fun abortedSessionGuardIsBoundedAndEvictsLeastRecentlyUsed() {
        val receiver = VoiceNoteReceiver(maxRememberedAborts = 1)
        val abort1 = signal(VoiceNoteSignal.Aborted(95, 1))
        val abort2 = signal(VoiceNoteSignal.Aborted(96, 1))
        val start1 = signal(VoiceNoteSignal.Started(95, 8_000, 1))
        val start2 = signal(VoiceNoteSignal.Started(96, 8_000, 1))

        assertNull(receiver.accept("peer", 7, abort1, 1))
        assertNull(receiver.accept("peer", 7, abort2, 2))
        assertNull(receiver.accept("peer", 7, start2, 3))
        assertNull(receiver.accept("peer", 7, start1, 4))
        assertEquals(1, receiver.pendingSessionCount())
    }

    @Test
    fun sessionsAreIsolatedBySenderAndChannel() {
        val receiver = VoiceNoteReceiver()
        receiver.accept("peer-a", 1, signal(VoiceNoteSignal.Started(5, 8_000, 1)), 1)
        receiver.accept("peer-b", 1, signal(VoiceNoteSignal.Started(5, 8_000, 1)), 2)
        receiver.accept("peer-a", 2, signal(VoiceNoteSignal.Started(5, 8_000, 1)), 3)
        assertEquals(3, receiver.pendingSessionCount())
    }


    @Test
    fun recoversAfterMissingFrameArrivesLateAfterTransportReconnect() {
        val receiver = VoiceNoteReceiver()
        assertNull(receiver.accept("peer", 7, signal(VoiceNoteSignal.Started(91, 8_000, 1_000)), 1))
        assertNull(receiver.accept("peer", 7, signal(VoiceNoteSignal.Finished(91, 3, 600)), 2))
        assertNull(receiver.accept("peer", 7, frame(91, 0), 3))
        assertNull(receiver.accept("peer", 7, frame(91, 2), 4))
        assertEquals(1, receiver.pendingSessionCount())

        // A delayed packet arrives after the transport reconnects.
        val completed = receiver.accept("peer", 7, frame(91, 1), 5)
        assertNotNull(completed)
        assertTrue(completed!!.isComplete)
        assertEquals(listOf(0L, 1L, 2L), completed.frames.map { it.sequenceNumber })
        assertEquals(0, receiver.pendingSessionCount())
    }

    @Test
    fun conflictingDuplicateControlPacketsCannotRewriteSessionMetadata() {
        val receiver = VoiceNoteReceiver()
        assertNull(receiver.accept("peer", 7, signal(VoiceNoteSignal.Started(92, 8_000, 1_000)), 1))
        assertNull(receiver.accept("peer", 7, signal(VoiceNoteSignal.Finished(92, 2, 400)), 2))

        // Conflicting retransmissions must not replace the first authenticated metadata.
        assertNull(receiver.accept("peer", 7, signal(VoiceNoteSignal.Started(92, 16_000, 2_000)), 3))
        assertNull(receiver.accept("peer", 7, signal(VoiceNoteSignal.Finished(92, 3, 600)), 4))
        assertNull(receiver.accept("peer", 7, frame(92, 0), 5))

        val complete = receiver.accept("peer", 7, frame(92, 1), 6)
        assertNotNull(complete)
        assertTrue(complete!!.isComplete)
        assertEquals(8_000, complete.sampleRateHz)
        assertEquals(2, complete.totalFrames)
        assertEquals(400L, complete.durationMillis)
        assertEquals(listOf(0L, 1L), complete.frames.map { it.sequenceNumber })
        assertEquals(0, receiver.pendingSessionCount())
    }

    @Test
    fun delayedAbortCannotClearCompletedSessionReplayProtection() {
        val receiver = VoiceNoteReceiver()
        val started = signal(VoiceNoteSignal.Started(93, 8_000, 1_000))
        val finished = signal(VoiceNoteSignal.Finished(93, 2, 400))
        val frame0 = frame(93, 0)
        val frame1 = frame(93, 1)

        assertNull(receiver.accept("peer", 7, started, 1))
        assertNull(receiver.accept("peer", 7, finished, 2))
        assertNull(receiver.accept("peer", 7, frame0, 3))
        assertNotNull(receiver.accept("peer", 7, frame1, 4))
        assertEquals(0, receiver.pendingSessionCount())

        // A delayed ABORTED packet must not reopen an already completed session.
        assertNull(receiver.accept("peer", 7, signal(VoiceNoteSignal.Aborted(93, 1)), 5))
        assertNull(receiver.accept("peer", 7, started, 6))
        assertNull(receiver.accept("peer", 7, finished, 7))
        assertNull(receiver.accept("peer", 7, frame0, 8))
        assertNull(receiver.accept("peer", 7, frame1, 9))
        assertEquals(0, receiver.pendingSessionCount())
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
