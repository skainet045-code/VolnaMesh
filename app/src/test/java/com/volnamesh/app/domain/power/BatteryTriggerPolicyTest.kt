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

    @Test
    fun pendingClaimDoesNotFireAgainUntilItBecomesStale() {
        val now = 1_000_000L
        assertFalse(BatteryTriggerPolicy.shouldClaim(true, 5, false, false, now - 30_000L, now))
        assertTrue(BatteryTriggerPolicy.shouldClaim(
            true, 5, false, false,
            now - BatteryTriggerPolicy.PENDING_RETRY_AFTER_MILLIS, now
        ))
    }

    @Test
    fun pendingClaimCanBeRecoveredAfterProcessDeathButNeverAfterSuccess() {
        val now = 2_000_000L
        assertTrue(BatteryTriggerPolicy.shouldClaim(true, 4, false, false, now - 120_000L, now))
        assertFalse(BatteryTriggerPolicy.shouldClaim(true, 4, false, true, now - 120_000L, now))
    }

    @Test
    fun pendingClaimIsNotRetriedWhileChargingOrWhenDisabled() {
        val pendingAt = 1_000L
        val now = pendingAt + BatteryTriggerPolicy.PENDING_RETRY_AFTER_MILLIS * 2
        assertFalse(BatteryTriggerPolicy.shouldClaim(false, 5, false, false, pendingAt, now))
        assertFalse(BatteryTriggerPolicy.shouldClaim(true, 5, true, false, pendingAt, now))
    }
}
