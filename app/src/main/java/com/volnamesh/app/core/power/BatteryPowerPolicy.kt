package com.volnamesh.app.core.power

object BatteryPowerPolicy {
    const val LOW_BATTERY_THRESHOLD_PERCENT = 20

    fun isBridgeAllowed(
        userEnabled: Boolean,
        batteryPercent: Int,
        systemLow: Boolean
    ): Boolean {
        require(batteryPercent in 0..100)
        return userEnabled &&
            !systemLow &&
            batteryPercent >= LOW_BATTERY_THRESHOLD_PERCENT
    }
}
