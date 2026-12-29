package com.volnamesh.app.domain.audio

import org.junit.Assert.*
import org.junit.Test

class VoiceJitterBufferTest {
    @Test
    fun emitsFramesInSequenceOrderWhenPacketsArriveOutOfOrder() {
        val buffer = VoiceJitterBuffer<String>()
        assertTrue(buffer.offer(1, "second"))
        assertTrue(buffer.offer(0, "first"))
        assertEquals(VoiceJitterBuffer.PollResult.Frame(0, "first"), buffer.poll(0))
        assertEquals(VoiceJitterBuffer.PollResult.Frame(1, "second"), buffer.poll(1))
    }

    @Test
    fun waitsBrieflyForMissingFrameThenReportsGap() {
        val buffer = VoiceJitterBuffer<String>(maxGapWaitMillis = 50)
        assertTrue(buffer.offer(2, "third"))
        assertNull(buffer.poll(100))
        assertNull(buffer.poll(149))
        assertEquals(VoiceJitterBuffer.PollResult.Gap(2), buffer.poll(150))
        assertEquals(VoiceJitterBuffer.PollResult.Frame(2, "third"), buffer.poll(151))
    }

    @Test
    fun reportsDroppedCaptureFrameAsSequenceGap() {
        val buffer = VoiceJitterBuffer<String>(maxGapWaitMillis = 0)
        assertTrue(buffer.offer(0, "captured-0"))
        assertTrue(buffer.offer(2, "captured-2"))

        assertEquals(VoiceJitterBuffer.PollResult.Frame(0, "captured-0"), buffer.poll(0))
        assertEquals(VoiceJitterBuffer.PollResult.Gap(1), buffer.poll(1))
        assertEquals(VoiceJitterBuffer.PollResult.Frame(2, "captured-2"), buffer.poll(2))
    }

    @Test
    fun rejectsDuplicatesAndLateFrames() {
        val buffer = VoiceJitterBuffer<String>()
        assertTrue(buffer.offer(0, "first"))
        assertFalse(buffer.offer(0, "duplicate"))
        assertEquals(VoiceJitterBuffer.PollResult.Frame(0, "first"), buffer.poll(0))
        assertFalse(buffer.offer(0, "late"))
    }

    @Test
    fun bufferIsBoundedAndPreservesClosestFutureFrames() {
        val buffer = VoiceJitterBuffer<String>(maxPendingFrames = 2)
        assertTrue(buffer.offer(5, "five"))
        assertTrue(buffer.offer(3, "three"))
        assertFalse(buffer.offer(9, "nine"))
        assertTrue(buffer.offer(2, "two"))
        assertEquals(2, buffer.pendingCount())
        assertEquals(VoiceJitterBuffer.PollResult.Gap(2), buffer.poll(0).let { buffer.poll(60) })
    }

    @Test
    fun clearResetsSequenceAndPendingFrames() {
        val buffer = VoiceJitterBuffer<String>()
        assertTrue(buffer.offer(0, "first"))
        buffer.clear()
        assertEquals(0, buffer.expectedSequence())
        assertEquals(0, buffer.pendingCount())
        assertTrue(buffer.offer(0, "again"))
    }
}
