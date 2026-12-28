package com.volnamesh.app.core.audio

enum class AudioRoutePreference {
    AUTO,
    SPEAKER,
    HEADSET
}

enum class AudioRouteDevice {
    BLUETOOTH_LE,
    BLUETOOTH_SCO,
    WIRED_HEADSET,
    WIRED_HEADPHONES,
    USB_HEADSET,
    BUILT_IN_SPEAKER
}

/** Pure selection policy; actual route requests are delegated to AudioManager. */
object AudioRoutePolicy {
    private val headsetPriority = listOf(
        AudioRouteDevice.BLUETOOTH_LE,
        AudioRouteDevice.BLUETOOTH_SCO,
        AudioRouteDevice.WIRED_HEADSET,
        AudioRouteDevice.WIRED_HEADPHONES,
        AudioRouteDevice.USB_HEADSET
    )

    fun choose(
        preference: AudioRoutePreference,
        available: Set<AudioRouteDevice>
    ): AudioRouteDevice? = when (preference) {
        AudioRoutePreference.SPEAKER ->
            AudioRouteDevice.BUILT_IN_SPEAKER.takeIf(available::contains)
        AudioRoutePreference.AUTO,
        AudioRoutePreference.HEADSET -> headsetPriority.firstOrNull(available::contains)
            ?: AudioRouteDevice.BUILT_IN_SPEAKER.takeIf(available::contains)
    }
}
