package com.volnamesh.app.domain.audio

import org.junit.Assert.*
import org.junit.Test

class VoiceNoteProtocolTest {
    @Test fun startAndFinishSignalsRoundTrip() {
        val started = VoiceNoteSignal.Started(77, 8_000, 1_700_000_000_000)
        val finished = VoiceNoteSignal.Finished(77, 3, 600)
        val aborted = VoiceNoteSignal.Aborted(77, 2)
        assertEquals(started, VoiceNoteSignalCodec.decode(VoiceNoteSignalCodec.encode(started)))
        assertEquals(finished, VoiceNoteSignalCodec.decode(VoiceNoteSignalCodec.encode(finished)))
        assertEquals(aborted, VoiceNoteSignalCodec.decode(VoiceNoteSignalCodec.encode(aborted)))
    }

    @Test fun rejectsMalformedSignalAndUnboundedFrameCount() {
        val encoded = VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(9, 2, 400))
        assertThrows(IllegalArgumentException::class.java) {
            VoiceNoteSignalCodec.decode(encoded.copyOf(encoded.size - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VoiceNoteSignalCodec.encode(VoiceNoteSignal.Finished(9, 901, 400))
        }
    }

    @Test fun assemblesOutOfOrderFramesOnlyAfterStartAndFinish() {
        val assembler = VoiceNoteAssembler()
        val key = VoiceNoteSessionKey("peer", 4, 12)
        val frame1 = frame(12, 1)
        val frame0 = frame(12, 0)
        val afterFrame = assembler.acceptFrame("peer", 4, frame1, 10)!!
        assertFalse(afterFrame.isComplete)
        assembler.acceptSignal("peer", 4, VoiceNoteSignal.Finished(12, 2, 400), 11)
        val afterStart = assembler.acceptSignal("peer", 4, VoiceNoteSignal.Started(12, 8_000, 100), 12)!!
        assertFalse(afterStart.isComplete)
        val complete = assembler.acceptFrame("peer", 4, frame0, 13)!!
        assertTrue(complete.isComplete)
        assertEquals(listOf(0L, 1L), complete.frames.map { it.sequenceNumber })
        assertTrue(complete.missingSequences.isEmpty())
        assertEquals(key, complete.key)
    }

    @Test fun reportsGapsAndRejectsDuplicateFrames() {
        val assembler = VoiceNoteAssembler()
        assembler.acceptSignal("peer", 1, VoiceNoteSignal.Started(3, 8_000, 1), 1)
        assembler.acceptFrame("peer", 1, frame(3, 0), 2)
        val result = assembler.acceptSignal("peer", 1, VoiceNoteSignal.Finished(3, 3, 600), 3)!!
        assertEquals(listOf(1L, 2L), result.missingSequences)
        val duplicate = assembler.acceptFrame("peer", 1, frame(3, 0), 4)!!
        assertEquals(1, duplicate.frames.size)
    }

    @Test fun rejectsFramesWithSampleRateDifferentFromSessionMetadata() {
        val assembler = VoiceNoteAssembler()
        assembler.acceptSignal("peer", 1, VoiceNoteSignal.Started(8, 8_000, 1), 1)
        val result = assembler.acceptFrame(
            "peer", 1,
            VoiceFrame(8, 0, 16_000, 1_600, byteArrayOf(1, 2, 3)),
            2
        )!!
        assertTrue(result.frames.isEmpty())
        assertFalse(result.isComplete)
    }

    @Test fun enforcesSessionLimitAndExpiresIncompleteSessions() {
        val assembler = VoiceNoteAssembler(maxSessions = 1, expiryMillis = 50)
        assertNotNull(assembler.acceptSignal("a", 1, VoiceNoteSignal.Started(1, 8_000, 1), 10))
        assertNull(assembler.acceptSignal("b", 1, VoiceNoteSignal.Started(2, 8_000, 1), 11))
        assertEquals(1, assembler.pruneExpired(60))
        assertEquals(0, assembler.sessionCount())
        assertNotNull(assembler.acceptSignal("b", 1, VoiceNoteSignal.Started(2, 8_000, 1), 61))
    }

    @Test fun rejectsFramesBeyondDeclaredEndAndFrameLimit() {
        val assembler = VoiceNoteAssembler()
        assembler.acceptSignal("peer", 1, VoiceNoteSignal.Finished(5, 1, 200), 1)
        val result = assembler.acceptFrame("peer", 1, frame(5, 1), 2)!!
        assertTrue(result.frames.isEmpty())
        val beyondLimit = assembler.acceptFrame("peer", 1, frame(5, 900), 3)!!
        assertEquals(0, beyondLimit.frames.size)
        assertFalse(beyondLimit.isComplete)
    }


    @Test fun abortSignalRemovesIncompleteAssembly() {
        val assembler = VoiceNoteAssembler()
        assembler.acceptSignal("peer", 1, VoiceNoteSignal.Started(19, 8_000, 1), 1)
        assembler.acceptFrame("peer", 1, frame(19, 0), 2)
        assertEquals(1, assembler.sessionCount())
        val aborted = VoiceNoteSignal.Aborted(19, 1)
        assertNull(assembler.acceptSignal("peer", 1, aborted, 3))
        assertEquals(0, assembler.sessionCount())
    }

    private fun frame(session: Long, sequence: Long) = VoiceFrame(
        sessionId = session,
        sequenceNumber = sequence,
        sampleRateHz = 8_000,
        sampleCount = 1_600,
        encodedAudio = byteArrayOf(1, 2, 3)
    )
}
