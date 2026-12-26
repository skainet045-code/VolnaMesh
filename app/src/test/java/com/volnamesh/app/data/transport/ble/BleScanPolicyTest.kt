package com.volnamesh.app.data.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Test
import com.volnamesh.app.core.power.PowerProfile

class BleScanPolicyTest {
    @Test
    fun screenOnOrPttUsesLowLatency() {
        assertEquals(
            BleScanMode.LOW_LATENCY,
            BleScanPolicy.resolve(screenInteractive = true, pttActive = false, batteryPercent = 80, batteryLow = false)
        )
        assertEquals(
            BleScanMode.LOW_LATENCY,
            BleScanPolicy.resolve(screenInteractive = false, pttActive = true, batteryPercent = 80, batteryLow = false)
        )
    }

    @Test
    fun screenOffUsesBalancedDutyCycle() {
        assertEquals(
            BleScanMode.BALANCED,
            BleScanPolicy.resolve(screenInteractive = false, pttActive = false, batteryPercent = 60, batteryLow = false)
        )
    }

    @Test
    fun batteryThresholdAndBatteryLowBroadcastOverrideInteractiveMode() {
        assertEquals(
            BleScanMode.ECONOMY,
            BleScanPolicy.resolve(screenInteractive = true, pttActive = true, batteryPercent = 19, batteryLow = false)
        )
        assertEquals(
            BleScanMode.ECONOMY,
            BleScanPolicy.resolve(screenInteractive = true, pttActive = true, batteryPercent = 30, batteryLow = true)
        )
    }
    @Test
    fun turboAndSurvivalProfilesOverrideBalancedActivityPolicy() {
        assertEquals(
            BleScanMode.LOW_LATENCY,
            BleScanPolicy.resolve(false, false, 75, false, PowerProfile.TURBO)
        )
        assertEquals(
            BleScanMode.ECONOMY,
            BleScanPolicy.resolve(true, true, 75, false, PowerProfile.SURVIVAL)
        )
    }

}
