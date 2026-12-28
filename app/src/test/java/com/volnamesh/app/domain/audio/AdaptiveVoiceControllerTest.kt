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
    @Test
    fun remoteLossAndPlcHoldResilientProfileBeforeUpgrade() {
        val controller = AdaptiveVoiceController(stableWindowsToUpgrade = 2)
        assertEquals(
            AdaptiveVoiceController.Profile.RESILIENT,
            controller.observeRemoteQuality(
                lossPercent = 12,
                jitterMillis = 90,
                plcFrames = 2,
                decodeErrors = 0
            )
        )
        repeat(49) {
            controller.observe(20, 0)
        }
        assertEquals(AdaptiveVoiceController.Profile.RESILIENT, controller.currentProfile())
        controller.observe(20, 0)
        assertEquals(AdaptiveVoiceController.Profile.RESILIENT, controller.currentProfile())
        controller.observe(20, 0)
        assertEquals(AdaptiveVoiceController.Profile.RESILIENT, controller.currentProfile())
        controller.observe(20, 0)
        assertEquals(AdaptiveVoiceController.Profile.BALANCED, controller.currentProfile())
    }

    @Test
    fun decoderErrorsForceResilientProfile() {
        val controller = AdaptiveVoiceController()
        assertEquals(
            AdaptiveVoiceController.Profile.RESILIENT,
            controller.observeRemoteQuality(
                lossPercent = 0,
                jitterMillis = 0,
                plcFrames = 0,
                decodeErrors = 1
            )
        )
    }

}
