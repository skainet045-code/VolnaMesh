package com.volnamesh.app.domain.sos

/** Pure angular helpers used by the offline compass UI. */
object CompassMath {
    /**
     * Returns the shortest signed clockwise angle from device north to the target.
     * The result is in [-180, 180], with an exact half-turn represented as +180.
     */
    fun relativeHeading(
        deviceAzimuthDegrees: Float,
        targetBearingDegrees: Float
    ): Float {
        require(deviceAzimuthDegrees.isFinite() && targetBearingDegrees.isFinite()) {
            "Compass angles must be finite"
        }
        val difference = normalize(targetBearingDegrees) - normalize(deviceAzimuthDegrees)
        val wrapped = ((difference + 540f) % 360f) - 180f
        return if (wrapped == -180f && difference > 0f) 180f else wrapped
    }

    fun normalize(degrees: Float): Float {
        require(degrees.isFinite()) { "Compass angle must be finite" }
        return ((degrees % 360f) + 360f) % 360f
    }
}
