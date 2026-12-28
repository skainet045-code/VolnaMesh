package com.volnamesh.app.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioRoutePolicyTest {
    @Test
    fun autoPrefersBluetoothLeThenClassicThenWiredThenSpeaker() {
        assertEquals(
            AudioRouteDevice.BLUETOOTH_LE,
            AudioRoutePolicy.choose(
                AudioRoutePreference.AUTO,
                setOf(AudioRouteDevice.BUILT_IN_SPEAKER, AudioRouteDevice.WIRED_HEADSET, AudioRouteDevice.BLUETOOTH_SCO, AudioRouteDevice.BLUETOOTH_LE)
            )
        )
        assertEquals(
            AudioRouteDevice.BLUETOOTH_SCO,
            AudioRoutePolicy.choose(
                AudioRoutePreference.AUTO,
                setOf(AudioRouteDevice.BUILT_IN_SPEAKER, AudioRouteDevice.BLUETOOTH_SCO, AudioRouteDevice.WIRED_HEADPHONES)
            )
        )
        assertEquals(
            AudioRouteDevice.WIRED_HEADSET,
            AudioRoutePolicy.choose(
                AudioRoutePreference.AUTO,
                setOf(AudioRouteDevice.BUILT_IN_SPEAKER, AudioRouteDevice.WIRED_HEADSET)
            )
        )
    }

    @Test
    fun headsetPreferenceFallsBackToSpeakerWhenNoHeadsetIsAvailable() {
        assertEquals(
            AudioRouteDevice.BUILT_IN_SPEAKER,
            AudioRoutePolicy.choose(AudioRoutePreference.HEADSET, setOf(AudioRouteDevice.BUILT_IN_SPEAKER))
        )
    }

    @Test
    fun speakerPreferenceDoesNotSelectAHeadset() {
        assertEquals(
            AudioRouteDevice.BUILT_IN_SPEAKER,
            AudioRoutePolicy.choose(
                AudioRoutePreference.SPEAKER,
                setOf(AudioRouteDevice.BLUETOOTH_SCO, AudioRouteDevice.BUILT_IN_SPEAKER)
            )
        )
        assertNull(AudioRoutePolicy.choose(AudioRoutePreference.SPEAKER, setOf(AudioRouteDevice.BLUETOOTH_SCO)))
    }
}
