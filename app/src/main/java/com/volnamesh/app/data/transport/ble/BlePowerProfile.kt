package com.volnamesh.app.data.transport.ble

enum class BlePowerMode {
    LOW_LATENCY,
    BALANCED,
    ECO
}

/** Pure power/capability policy, kept separate from Android Bluetooth APIs. */
object BlePowerProfile {
    const val BATTERY_LOW_PERCENT = 15

    fun select(
        screenInteractive: Boolean,
        pttActive: Boolean,
        batteryPercent: Int
    ): BlePowerMode {
        require(batteryPercent in 0..100)
        if (batteryPercent <= BATTERY_LOW_PERCENT) return BlePowerMode.ECO
        if (screenInteractive || pttActive) return BlePowerMode.LOW_LATENCY
        return BlePowerMode.BALANCED
    }

    /** Android requires both controller capabilities for the extended Coded PHY path. */
    fun supportsLongRange(
        codedPhySupported: Boolean,
        extendedAdvertisingSupported: Boolean
    ): Boolean = codedPhySupported && extendedAdvertisingSupported
}
