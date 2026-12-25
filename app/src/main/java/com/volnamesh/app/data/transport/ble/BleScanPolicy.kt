package com.volnamesh.app.data.transport.ble

enum class BleScanMode {
    LOW_LATENCY,
    BALANCED,
    ECONOMY
}

/** Adaptive policy; Android/OEM background scan scheduling is still best-effort. */
object BleScanPolicy {
    const val LOW_BATTERY_THRESHOLD_PERCENT = 15

    fun resolve(
        screenInteractive: Boolean,
        pttActive: Boolean,
        batteryPercent: Int,
        batteryLow: Boolean
    ): BleScanMode {
        require(batteryPercent in 0..100)
        if (batteryLow || batteryPercent <= LOW_BATTERY_THRESHOLD_PERCENT) {
            return BleScanMode.ECONOMY
        }
        return if (screenInteractive || pttActive) {
            BleScanMode.LOW_LATENCY
        } else {
            BleScanMode.BALANCED
        }
    }
}
