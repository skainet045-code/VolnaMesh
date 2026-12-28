package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class BleSosBeaconFreshnessTest {
    @Test
    fun keepsOnlySosMarkersSeenWithinTheFreshnessWindow() {
        val retained = BleSosBeaconFreshness.retainFresh(
            lastSeenByAddress = mapOf(
                "fresh" to 90_000L,
                "boundary" to 70_000L,
                "stale" to 69_999L
            ),
            nowEpochMillis = 100_000L,
            maxAgeMillis = 30_000L
        )

        assertEquals(setOf("fresh", "boundary"), retained)
    }

    @Test
    fun removesMarkersWithFutureTimestampsAfterClockMovesBackwards() {
        val retained = BleSosBeaconFreshness.retainFresh(
            lastSeenByAddress = mapOf("future" to 101_000L, "valid" to 99_000L),
            nowEpochMillis = 100_000L,
            maxAgeMillis = 30_000L
        )

        assertEquals(setOf("valid"), retained)
    }

    @Test
    fun returnsEmptySetWhenNoSosBeaconsWereObserved() {
        assertEquals(
            emptySet<String>(),
            BleSosBeaconFreshness.retainFresh(emptyMap(), 100_000L, 30_000L)
        )
    }
}
