package com.volnamesh.app.data.transport.ble

import com.volnamesh.app.core.power.PowerProfile

enum class BleScanMode {
    LOW_LATENCY,
    BALANCED,
    ECONOMY
}

/** Adaptive policy; Android/OEM background scan scheduling is still best-effort. */
object BleScanPolicy {
    const val LOW_BATTERY_THRESHOLD_PERCENT = 20

    fun resolve(
        screenInteractive: Boolean,
        pttActive: Boolean,
        batteryPercent: Int,
        batteryLow: Boolean,
        powerProfile: PowerProfile = PowerProfile.BALANCED
    ): BleScanMode {
        require(batteryPercent in 0..100)
        if (powerProfile == PowerProfile.SURVIVAL || batteryLow || batteryPercent < LOW_BATTERY_THRESHOLD_PERCENT) {
            return BleScanMode.ECONOMY
        }
        if (powerProfile == PowerProfile.TURBO) return BleScanMode.LOW_LATENCY
        return if (screenInteractive || pttActive) {
            BleScanMode.LOW_LATENCY
        } else {
            BleScanMode.BALANCED
        }
    }
}
