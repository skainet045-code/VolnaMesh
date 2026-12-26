package com.volnamesh.app.domain.mesh

/** Rejects expired or implausibly future-dated SOS location claims. */
object SosFreshnessPolicy {
    fun isFresh(
        createdAtEpochMillis: Long,
        nowEpochMillis: Long,
        maxAgeMillis: Long,
        futureToleranceMillis: Long
    ): Boolean {
        if (createdAtEpochMillis <= 0L || nowEpochMillis < 0L ||
            maxAgeMillis < 0L || futureToleranceMillis < 0L
        ) return false

        return if (createdAtEpochMillis > nowEpochMillis) {
            createdAtEpochMillis - nowEpochMillis <= futureToleranceMillis
        } else {
            nowEpochMillis - createdAtEpochMillis <= maxAgeMillis
        }
    }
}
