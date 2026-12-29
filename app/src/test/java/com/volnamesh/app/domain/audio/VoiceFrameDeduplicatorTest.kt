package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceFrameDeduplicatorTest {
    @Test
    fun sameFrameIsRejectedButNewSessionMayReuseSequence() {
        val deduplicator = VoiceFrameDeduplicator()
        assertTrue(deduplicator.accept("0011223344556677", 7, 10L, 0L))
        assertFalse(deduplicator.accept("0011223344556677", 7, 10L, 0L))
        assertTrue(deduplicator.accept("0011223344556677", 7, 11L, 0L))
    }

    @Test
    fun sameSenderAndSessionCanUseSameSequenceInDifferentChannels() {
        val deduplicator = VoiceFrameDeduplicator()
        assertTrue(deduplicator.accept("0011223344556677", 3, 10L, 0L))
        assertTrue(deduplicator.accept("0011223344556677", 4, 10L, 0L))
        assertFalse(deduplicator.accept("0011223344556677", 3, 10L, 0L))
        assertFalse(deduplicator.accept("0011223344556677", 4, 10L, 0L))
    }

    @Test
    fun differentSendersHaveIndependentFrameIdentities() {
        val deduplicator = VoiceFrameDeduplicator()
        assertTrue(deduplicator.accept("0011223344556677", 7, 10L, 4L))
        assertTrue(deduplicator.accept("8899aabbccddeeff", 7, 10L, 4L))
    }

    @Test
    fun leastRecentlyUsedEntriesAreEvictedAtCapacity() {
        val deduplicator = VoiceFrameDeduplicator(maxEntries = 2)
        assertTrue(deduplicator.accept("a", 1, 1L, 1L))
        assertTrue(deduplicator.accept("b", 1, 1L, 1L))
        assertFalse(deduplicator.accept("a", 1, 1L, 1L)) // duplicate is rejected while refreshing A
        assertTrue(deduplicator.accept("c", 1, 1L, 1L)) // evict B
        assertFalse(deduplicator.accept("a", 1, 1L, 1L))
        assertTrue(deduplicator.accept("b", 1, 1L, 1L))
        assertEquals(2, deduplicator.size())
    }

    @Test
    fun clearAllowsPreviouslySeenFramesAgain() {
        val deduplicator = VoiceFrameDeduplicator()
        assertTrue(deduplicator.accept("node", 1, 2L, 3L))
        deduplicator.clear()
        assertTrue(deduplicator.accept("node", 1, 2L, 3L))
    }
}
