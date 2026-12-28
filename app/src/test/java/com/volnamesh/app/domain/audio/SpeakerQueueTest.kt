package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerQueueTest {
    @Test
    fun oneSpeakerOwnsTheAirUntilReleased() {
        val queue = SpeakerQueue<Int>(maxFramesPerSpeaker = 4, maxSpeakers = 3)

        assertTrue(queue.offer("ALPHA", 1))
        assertTrue(queue.offer("BRAVO", 2))
        assertEquals("ALPHA", queue.activeSpeaker)
        assertEquals("ALPHA", queue.poll()?.speakerId)
        assertEquals("BRAVO", queue.releaseActive("ALPHA"))
        assertEquals("BRAVO", queue.activeSpeaker)
        assertEquals(2, queue.poll()?.value)
    }

    @Test
    fun framesFromSameSpeakerRemainFifo() {
        val queue = SpeakerQueue<String>(maxFramesPerSpeaker = 4, maxSpeakers = 2)
        queue.offer("ALPHA", "one")
        queue.offer("ALPHA", "two")
        queue.offer("ALPHA", "three")

        assertEquals(listOf("one", "two", "three"), listOf(
            queue.poll()?.value,
            queue.poll()?.value,
            queue.poll()?.value
        ))
    }

    @Test
    fun perSpeakerQueueIsBounded() {
        val queue = SpeakerQueue<Int>(maxFramesPerSpeaker = 2, maxSpeakers = 3)
        assertTrue(queue.offer("ALPHA", 1))
        assertTrue(queue.offer("ALPHA", 2))
        assertFalse(queue.offer("ALPHA", 3))
    }

    @Test
    fun numberOfConcurrentSpeakersIsBounded() {
        val queue = SpeakerQueue<Int>(maxFramesPerSpeaker = 2, maxSpeakers = 2)
        assertTrue(queue.offer("ALPHA", 1))
        assertTrue(queue.offer("BRAVO", 2))
        assertFalse(queue.offer("CHARLIE", 3))
        queue.releaseActive("ALPHA")
        assertTrue(queue.offer("CHARLIE", 4))
    }

    @Test
    fun wrongSpeakerCannotReleaseCurrentSpeaker() {
        val queue = SpeakerQueue<Int>()
        queue.offer("ALPHA", 1)
        assertNull(queue.releaseActive("BRAVO"))
        assertEquals("ALPHA", queue.activeSpeaker)
    }
}
