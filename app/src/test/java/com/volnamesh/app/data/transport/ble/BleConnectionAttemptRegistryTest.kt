package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BleConnectionAttemptRegistryTest {
    @Test
    fun newerAttemptInvalidatesOlderAttemptForSameAddress() {
        val registry = BleConnectionAttemptRegistry()

        val first = registry.begin(ADDRESS)
        val second = registry.begin(ADDRESS)

        assertNotEquals(first, second)
        assertFalse(registry.isCurrent(ADDRESS, first))
        assertTrue(registry.isCurrent(ADDRESS, second))
    }

    @Test
    fun finishingOldAttemptCannotRemoveNewAttempt() {
        val registry = BleConnectionAttemptRegistry()

        val oldAttempt = registry.begin(ADDRESS)
        val newAttempt = registry.begin(ADDRESS)

        assertFalse(registry.finish(ADDRESS, oldAttempt))
        assertTrue(registry.isCurrent(ADDRESS, newAttempt))
    }

    @Test
    fun finishOnlyRemovesMatchingCurrentAttempt() {
        val registry = BleConnectionAttemptRegistry()
        val attempt = registry.begin(ADDRESS)

        assertTrue(registry.finish(ADDRESS, attempt))
        assertFalse(registry.isCurrent(ADDRESS, attempt))
        assertFalse(registry.finish(ADDRESS, attempt))
    }

    @Test
    fun clearInvalidatesAttemptsAcrossStopAndRestart() {
        val registry = BleConnectionAttemptRegistry()
        val beforeStop = registry.begin(ADDRESS)

        registry.clear()

        assertFalse(registry.isCurrent(ADDRESS, beforeStop))
        val afterRestart = registry.begin(ADDRESS)
        assertNotEquals(beforeStop, afterRestart)
        assertTrue(registry.isCurrent(ADDRESS, afterRestart))
    }

    @Test
    fun attemptsForDifferentAddressesAreIndependent() {
        val registry = BleConnectionAttemptRegistry()
        val first = registry.begin(ADDRESS)
        val second = registry.begin(OTHER_ADDRESS)

        assertTrue(registry.isCurrent(ADDRESS, first))
        assertTrue(registry.isCurrent(OTHER_ADDRESS, second))
        assertTrue(registry.finish(ADDRESS, first))
        assertTrue(registry.isCurrent(OTHER_ADDRESS, second))
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:01"
        const val OTHER_ADDRESS = "AA:BB:CC:DD:EE:02"
    }
}
