package com.volnamesh.app.core.power

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryPowerPolicyTest {
    @Test
    fun bridgeIsAllowedAboveLowBatteryThreshold() {
        assertTrue(BatteryPowerPolicy.isBridgeAllowed(
            userEnabled = true,
            batteryPercent = 16,
            systemLow = false
        ))
    }

    @Test
    fun bridgeIsDisabledAtOrBelowFifteenPercent() {
        assertFalse(BatteryPowerPolicy.isBridgeAllowed(true, 15, false))
        assertFalse(BatteryPowerPolicy.isBridgeAllowed(true, 4, false))
    }

    @Test
    fun systemLowBroadcastDisablesBridgeRegardlessOfDisplayedPercent() {
        assertFalse(BatteryPowerPolicy.isBridgeAllowed(true, 80, true))
    }

    @Test
    fun userPreferenceCanDisableBridgeAtAnyBatteryLevel() {
        assertFalse(BatteryPowerPolicy.isBridgeAllowed(false, 100, false))
    }
}
