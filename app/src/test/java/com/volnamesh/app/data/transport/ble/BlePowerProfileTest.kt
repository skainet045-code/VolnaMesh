package com.volnamesh.app.data.transport.ble

import org.junit.Assert.*
import org.junit.Test

class BlePowerProfileTest {
    @Test
    fun activeScreenOrPttSelectsLowLatency() {
        assertEquals(BlePowerMode.LOW_LATENCY, BlePowerProfile.select(true, false, 80))
        assertEquals(BlePowerMode.LOW_LATENCY, BlePowerProfile.select(false, true, 80))
    }

    @Test
    fun screenOffWithoutPttSelectsBalancedMode() {
        assertEquals(BlePowerMode.BALANCED, BlePowerProfile.select(false, false, 80))
    }

    @Test
    fun batteryLowOverridesInteractiveMode() {
        assertEquals(BlePowerMode.ECO, BlePowerProfile.select(true, true, 14))
        assertEquals(BlePowerMode.ECO, BlePowerProfile.select(false, false, 15))
    }

    @Test
    fun longRangeRequiresBothCodedPhyAndExtendedAdvertising() {
        assertTrue(BlePowerProfile.supportsLongRange(true, true))
        assertFalse(BlePowerProfile.supportsLongRange(true, false))
        assertFalse(BlePowerProfile.supportsLongRange(false, true))
    }
}
