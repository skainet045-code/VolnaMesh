package com.volnamesh.app.domain.mesh

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SosFreshnessPolicyTest {
    @Test
    fun acceptsFreshTimestampAndExactMaximumAgeBoundary() {
        assertTrue(SosFreshnessPolicy.isFresh(9_000L, 10_000L, 1_000L, 30_000L))
        assertTrue(SosFreshnessPolicy.isFresh(10_000L, 10_000L, 1_000L, 30_000L))
    }

    @Test
    fun rejectsTimestampOlderThanMaximumAge() {
        assertFalse(SosFreshnessPolicy.isFresh(8_999L, 10_000L, 1_000L, 30_000L))
    }

    @Test
    fun acceptsFutureTimestampOnlyWithinTolerance() {
        assertTrue(SosFreshnessPolicy.isFresh(10_030L, 10_000L, 1_000L, 30L))
        assertFalse(SosFreshnessPolicy.isFresh(10_031L, 10_000L, 1_000L, 30L))
    }

    @Test
    fun rejectsInvalidTimestampsAndNegativePolicyValues() {
        assertFalse(SosFreshnessPolicy.isFresh(0L, 10_000L, 1_000L, 30L))
        assertFalse(SosFreshnessPolicy.isFresh(-1L, 10_000L, 1_000L, 30L))
        assertFalse(SosFreshnessPolicy.isFresh(1L, -1L, 1_000L, 30L))
        assertFalse(SosFreshnessPolicy.isFresh(1L, 10_000L, -1L, 30L))
        assertFalse(SosFreshnessPolicy.isFresh(1L, 10_000L, 1_000L, -1L))
    }
}
