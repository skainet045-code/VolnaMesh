package com.volnamesh.app.domain.power

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTriggerPolicyTest {
    @Test
    fun firesAtFivePercentWhenEnabledAndNotCharging() {
        assertTrue(
            BatteryTriggerPolicy.shouldFire(
                enabled = true,
                percent = 5,
                charging = false,
                alreadySent = false
            )
        )
    }

    @Test
    fun firesBelowFivePercentButNotAboveThreshold() {
        assertTrue(BatteryTriggerPolicy.shouldFire(true, 2, false, false))
        assertFalse(BatteryTriggerPolicy.shouldFire(true, 6, false, false))
    }

    @Test
    fun doesNotFireWhenDisabledChargingOrAlreadySent() {
        assertFalse(BatteryTriggerPolicy.shouldFire(false, 5, false, false))
        assertFalse(BatteryTriggerPolicy.shouldFire(true, 5, true, false))
        assertFalse(BatteryTriggerPolicy.shouldFire(true, 5, false, true))
    }

    @Test
    fun rearmsOnlyAfterChargingToTenPercent() {
        assertFalse(BatteryTriggerPolicy.shouldRearm(9, true))
        assertFalse(BatteryTriggerPolicy.shouldRearm(15, false))
        assertTrue(BatteryTriggerPolicy.shouldRearm(10, true))
    }
}
