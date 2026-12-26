package com.volnamesh.app.core.power

data class BatteryStatus(
    val percent: Int,
    val systemLow: Boolean
) {
    init {
        require(percent in 0..100) { "Battery percentage must be between 0 and 100" }
    }
}
