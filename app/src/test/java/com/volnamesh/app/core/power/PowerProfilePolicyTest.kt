package com.volnamesh.app.core.power

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerProfilePolicyTest {
    @Test
    fun batteryBelowTwentyAutomaticallyUsesSurvival() {
        val state = PowerProfilePolicy.resolve(PowerProfile.BALANCED, 19, false)
        assertEquals(PowerProfile.SURVIVAL, state.effective)
        assertTrue(state.automatic)
    }

    @Test
    fun exactTwentyPercentDoesNotAutomaticallyUseSurvival() {
        val state = PowerProfilePolicy.resolve(PowerProfile.BALANCED, 20, false)
        assertEquals(PowerProfile.BALANCED, state.effective)
        assertFalse(state.automatic)
    }

    @Test
    fun systemBatteryLowAutomaticallyUsesSurvival() {
        val state = PowerProfilePolicy.resolve(PowerProfile.TURBO, 55, true)
        assertEquals(PowerProfile.SURVIVAL, state.effective)
        assertTrue(state.automatic)
    }

    @Test
    fun manualSurvivalRemainsManualAboveTwentyPercent() {
        val state = PowerProfilePolicy.resolve(PowerProfile.SURVIVAL, 88, false)
        assertEquals(PowerProfile.SURVIVAL, state.effective)
        assertFalse(state.automatic)
    }

    @Test
    fun selectedProfileReturnsAfterAutomaticSurvivalConditionClears() {
        val state = PowerProfilePolicy.resolve(PowerProfile.TURBO, 25, false)
        assertEquals(PowerProfile.TURBO, state.effective)
        assertFalse(state.automatic)
    }

    @Test
    fun onlyTurboForcesLowLatencyWhileBalancedDependsOnActivity() {
        assertTrue(PowerProfilePolicy.shouldScanLowLatency(PowerProfile.TURBO, false, false))
        assertTrue(PowerProfilePolicy.shouldScanLowLatency(PowerProfile.BALANCED, false, true))
        assertFalse(PowerProfilePolicy.shouldScanLowLatency(PowerProfile.BALANCED, false, false))
        assertFalse(PowerProfilePolicy.shouldScanLowLatency(PowerProfile.SURVIVAL, true, true))
    }
}
