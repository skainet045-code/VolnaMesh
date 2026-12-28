package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NostrTimestampRandomizerTest {
    @Test
    fun randomizesTimestampWithinFortyEightHourWindow() {
        val now = 1_700_000_000L

        assertEquals(now, NostrTimestampRandomizer.randomize(now, 0))
        assertEquals(now - 86_400L, NostrTimestampRandomizer.randomize(now, 86_400))
        assertEquals(now - 172_800L, NostrTimestampRandomizer.randomize(now, 172_800))
    }

    @Test
    fun clampsAtEpochForSmallTimestamps() {
        assertEquals(0L, NostrTimestampRandomizer.randomize(10L, 20))
    }

    @Test
    fun rejectsInvalidTimestampAndOffset() {
        assertThrows(IllegalArgumentException::class.java) {
            NostrTimestampRandomizer.randomize(-1L, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NostrTimestampRandomizer.randomize(100L, -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NostrTimestampRandomizer.randomize(100L, 172_801)
        }
    }

    @Test
    fun independentOffsetsProduceIndependentSealAndGiftWrapTimes() {
        val now = 1_700_000_000L
        val sealTimestamp = NostrTimestampRandomizer.randomize(now, 17)
        val giftWrapTimestamp = NostrTimestampRandomizer.randomize(now, 91_337)

        assertEquals(now - 17L, sealTimestamp)
        assertEquals(now - 91_337L, giftWrapTimestamp)
        assertNotEquals(sealTimestamp, giftWrapTimestamp)
    }
}
