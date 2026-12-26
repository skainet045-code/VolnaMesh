package com.volnamesh.app.core.power

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryPowerPolicyTest {
    @Test
    fun bridgeIsAllowedAboveLowBatteryThreshold() {
        assertTrue(BatteryPowerPolicy.isBridgeAllowed(
            userEnabled = true,
            batteryPercent = 21,
            systemLow = false
        ))
    }

    @Test
    fun bridgeTurnsOffBelowTwentyPercentButRemainsAllowedAtTheBoundary() {
        assertTrue(BatteryPowerPolicy.isBridgeAllowed(true, 20, false))
        assertFalse(BatteryPowerPolicy.isBridgeAllowed(true, 19, false))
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
