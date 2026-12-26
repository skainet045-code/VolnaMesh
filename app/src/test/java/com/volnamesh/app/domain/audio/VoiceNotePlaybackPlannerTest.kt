package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class VoiceNotePlaybackPlannerTest {
    @Test
    fun createsDecodedPlanInSequenceOrder() {
        val snapshot = snapshot(
            complete = true,
            frames = listOf(frame(7L, 1L), frame(7L, 0L))
        )

        val plan = VoiceNotePlaybackPlanner.create(snapshot)

        assertNotNull(plan)
        assertEquals(8_000, plan?.sampleRateHz)
        assertEquals(2, plan?.frames?.size)
        assertEquals(1_600L, plan?.totalSamples)
        assertEquals(200L, plan?.durationMillis)
    }

    @Test
    fun rejectsIncompleteSnapshot() {
        assertNull(VoiceNotePlaybackPlanner.create(snapshot(complete = false, frames = listOf(frame(7L, 0L)))))
    }

    @Test
    fun rejectsWrongSessionAndInvalidEncodedAudio() {
        val wrongSession = snapshot(complete = true, frames = listOf(frame(8L, 0L)))
        assertNull(VoiceNotePlaybackPlanner.create(wrongSession))

        val malformed = VoiceFrame(
            sessionId = 7L,
            sequenceNumber = 0L,
            sampleRateHz = 8_000,
            sampleCount = 1,
            encodedAudio = byteArrayOf(1, 2, 3)
        )
        assertNull(VoiceNotePlaybackPlanner.create(snapshot(complete = true, frames = listOf(malformed))))
    }

    private fun snapshot(complete: Boolean, frames: List<VoiceFrame>) = VoiceNoteAssemblySnapshot(
        key = VoiceNoteSessionKey("0123456789abcdef", 1, 7L),
        sampleRateHz = 8_000,
        startedAtEpochMillis = 1_000L,
        totalFrames = 2,
        durationMillis = 200L,
        frames = frames,
        missingSequences = if (complete) emptyList() else listOf(1L),
        isComplete = complete
    )

    private fun frame(sessionId: Long, sequence: Long) = VoiceFrame(
        sessionId = sessionId,
        sequenceNumber = sequence,
        sampleRateHz = 8_000,
        sampleCount = 800,
        encodedAudio = VoiceCodec.encode(ShortArray(800) { 100 })
    )
}
