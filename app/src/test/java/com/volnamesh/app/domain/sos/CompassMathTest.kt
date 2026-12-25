package com.volnamesh.app.domain.sos

import org.junit.Assert.assertEquals
import org.junit.Test

class CompassMathTest {
    @Test
    fun relativeHeadingWrapsAcrossNorthClockwise() {
        assertEquals(2f, CompassMath.relativeHeading(359f, 1f), 0.001f)
    }

    @Test
    fun relativeHeadingWrapsAcrossNorthCounterClockwise() {
        assertEquals(-2f, CompassMath.relativeHeading(1f, 359f), 0.001f)
    }

    @Test
    fun relativeHeadingUsesSignedHalfTurn() {
        assertEquals(180f, CompassMath.relativeHeading(0f, 180f), 0.001f)
    }

    @Test
    fun normalizesAnglesOutsideSingleTurn() {
        assertEquals(45f, CompassMath.relativeHeading(720f, 45f), 0.001f)
    }
}
