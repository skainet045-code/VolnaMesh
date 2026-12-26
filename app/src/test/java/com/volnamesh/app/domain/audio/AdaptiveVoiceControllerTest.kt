package com.volnamesh.app.domain.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveVoiceControllerTest {
    @Test
    fun congestionImmediatelySelectsResilientProfile() {
        val controller = AdaptiveVoiceController()
        assertEquals(
            AdaptiveVoiceController.Profile.RESILIENT,
            controller.observe(220, 0)
        )
        assertEquals(16_000, controller.currentProfile().bitrateBps)
        assertEquals(true, controller.currentProfile().fec)
    }

    @Test
    fun oneDroppedCaptureFrameSelectsBalancedProfile() {
        val controller = AdaptiveVoiceController()
        assertEquals(
            AdaptiveVoiceController.Profile.BALANCED,
            controller.observe(40, 1)
        )
        assertEquals(24_000, controller.currentProfile().bitrateBps)
    }

    @Test
    fun stableWindowsGraduallyRestoreHdProfile() {
        val controller = AdaptiveVoiceController(stableWindowsToUpgrade = 2)
        controller.observe(220, 0)
        assertEquals(AdaptiveVoiceController.Profile.RESILIENT, controller.currentProfile())

        controller.observe(20, 0)
        assertEquals(AdaptiveVoiceController.Profile.RESILIENT, controller.currentProfile())
        controller.observe(20, 0)
        assertEquals(AdaptiveVoiceController.Profile.BALANCED, controller.currentProfile())
        controller.observe(20, 0)
        controller.observe(20, 0)
        assertEquals(AdaptiveVoiceController.Profile.HD, controller.currentProfile())
    }

    @Test
    fun severeCongestionCannotBeImmediatelyUndoneByOneGoodWindow() {
        val controller = AdaptiveVoiceController(stableWindowsToUpgrade = 3)
        controller.observe(220, 0)
        controller.observe(20, 0)
        assertEquals(AdaptiveVoiceController.Profile.RESILIENT, controller.currentProfile())
    }
}
