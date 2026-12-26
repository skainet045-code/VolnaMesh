package com.volnamesh.app.domain.power

/** Pure one-shot policy for the 5% battery emergency beacon. */
object BatteryTriggerPolicy {
    const val TRIGGER_PERCENT = 5
    const val REARM_PERCENT = 10

    fun shouldFire(
        enabled: Boolean,
        percent: Int,
        charging: Boolean,
        alreadySent: Boolean
    ): Boolean =
        enabled && percent in 0..TRIGGER_PERCENT && !charging && !alreadySent

    fun shouldRearm(percent: Int, charging: Boolean): Boolean =
        charging && percent in REARM_PERCENT..100
}
