package com.volnamesh.app.data.transport.ble

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks the currently valid GATT connection attempt for each remote address.
 * Attempt IDs are never reused, including across transport stop/start cycles.
 */
internal class BleConnectionAttemptRegistry {
    private val sequence = AtomicLong(0L)
    private val currentAttempts = ConcurrentHashMap<String, Long>()

    fun begin(address: String): Long {
        require(address.isNotBlank())
        return sequence.incrementAndGet().also { attemptId ->
            currentAttempts[address] = attemptId
        }
    }

    fun isCurrent(address: String, attemptId: Long): Boolean =
        currentAttempts[address] == attemptId

    /** Removes an attempt only if it is still the current one for this address. */
    fun finish(address: String, attemptId: Long): Boolean =
        currentAttempts.remove(address, attemptId)

    fun clear() {
        currentAttempts.clear()
    }
}
