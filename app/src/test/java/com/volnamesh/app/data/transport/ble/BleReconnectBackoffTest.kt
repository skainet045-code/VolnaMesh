package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleReconnectBackoffTest {
    @Test
    fun firstFailureWaitsOneSecond() {
        val backoff = BleReconnectBackoff()

        backoff.recordFailure(ADDRESS, 10_000L)

        assertFalse(backoff.canAttempt(ADDRESS, 10_999L))
        assertTrue(backoff.canAttempt(ADDRESS, 11_000L))
    }

    @Test
    fun repeatedFailuresUseBoundedExponentialDelay() {
        val backoff = BleReconnectBackoff()

        backoff.recordFailure(ADDRESS, 0L)
        backoff.recordFailure(ADDRESS, 1_000L)
        backoff.recordFailure(ADDRESS, 3_000L)
        backoff.recordFailure(ADDRESS, 7_000L)
        backoff.recordFailure(ADDRESS, 15_000L)

        assertFalse(backoff.canAttempt(ADDRESS, 30_999L))
        assertTrue(backoff.canAttempt(ADDRESS, 31_000L))
    }

    @Test
    fun retryDelayIsCappedAtThirtySeconds() {
        val backoff = BleReconnectBackoff()
        var now = 0L
        repeat(6) {
            backoff.recordFailure(ADDRESS, now)
            now += 1_000L
        }

        assertFalse(backoff.canAttempt(ADDRESS, now + 28_999L))
        assertTrue(backoff.canAttempt(ADDRESS, now + 29_000L))
    }

    @Test
    fun peersHaveIndependentRetryWindows() {
        val backoff = BleReconnectBackoff()

        backoff.recordFailure(ADDRESS, 5_000L)

        assertFalse(backoff.canAttempt(ADDRESS, 5_999L))
        assertTrue(backoff.canAttempt(OTHER_ADDRESS, 5_000L))
    }

    @Test
    fun successfulConnectionResetsBackoff() {
        val backoff = BleReconnectBackoff()
        backoff.recordFailure(ADDRESS, 0L)
        backoff.recordFailure(ADDRESS, 1_000L)

        backoff.recordSuccess(ADDRESS)

        assertTrue(backoff.canAttempt(ADDRESS, 1_001L))
    }

    @Test
    fun clearRemovesRetryState() {
        val backoff = BleReconnectBackoff()
        backoff.recordFailure(ADDRESS, 0L)

        backoff.clear()

        assertTrue(backoff.canAttempt(ADDRESS, 1L))
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
        const val OTHER_ADDRESS = "AA:BB:CC:DD:EE:02"
    }
}
