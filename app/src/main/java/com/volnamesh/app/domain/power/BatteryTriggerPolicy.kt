package com.volnamesh.app.domain.power

/** Pure one-shot policy for the 5% battery emergency beacon. */
object BatteryTriggerPolicy {
    const val TRIGGER_PERCENT = 5
    const val REARM_PERCENT = 10
    const val PENDING_RETRY_AFTER_MILLIS = 60_000L

    fun shouldClaim(
        enabled: Boolean,
        percent: Int,
        charging: Boolean,
        alreadySent: Boolean,
        pendingSinceEpochMillis: Long?,
        nowEpochMillis: Long
    ): Boolean {
        if (!enabled || percent !in 0..TRIGGER_PERCENT || charging || alreadySent) return false
        if (pendingSinceEpochMillis == null) return true
        return nowEpochMillis >= pendingSinceEpochMillis &&
            nowEpochMillis - pendingSinceEpochMillis >= PENDING_RETRY_AFTER_MILLIS
    }

    fun shouldFire(
        enabled: Boolean,
        percent: Int,
        charging: Boolean,
        alreadySent: Boolean
    ): Boolean = shouldClaim(
        enabled = enabled,
        percent = percent,
        charging = charging,
        alreadySent = alreadySent,
        pendingSinceEpochMillis = null,
        nowEpochMillis = 0L
    )

    fun shouldRearm(percent: Int, charging: Boolean): Boolean =
        charging && percent in REARM_PERCENT..100
}
