package com.volnamesh.app.core.power

enum class PowerProfile {
    TURBO,
    BALANCED,
    SURVIVAL
}

data class EffectivePowerProfile(
    val selected: PowerProfile,
    val effective: PowerProfile,
    val automatic: Boolean
)

object PowerProfilePolicy {
    const val SURVIVAL_THRESHOLD_PERCENT = 20

    fun resolve(
        selected: PowerProfile,
        batteryPercent: Int,
        systemLow: Boolean
    ): EffectivePowerProfile {
        require(batteryPercent in 0..100)
        val automatic = selected != PowerProfile.SURVIVAL &&
            (batteryPercent < SURVIVAL_THRESHOLD_PERCENT || systemLow)
        return EffectivePowerProfile(
            selected = selected,
            effective = if (selected == PowerProfile.SURVIVAL || automatic) {
                PowerProfile.SURVIVAL
            } else {
                selected
            },
            automatic = automatic
        )
    }

    fun shouldScanLowLatency(
        profile: PowerProfile,
        screenInteractive: Boolean,
        pttActive: Boolean
    ): Boolean = when (profile) {
        PowerProfile.TURBO -> true
        PowerProfile.BALANCED -> screenInteractive || pttActive
        PowerProfile.SURVIVAL -> false
    }
}
