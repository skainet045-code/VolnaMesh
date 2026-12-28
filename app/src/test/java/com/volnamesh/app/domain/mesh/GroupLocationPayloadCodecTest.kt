package com.volnamesh.app.domain.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GroupLocationPayloadCodecTest {
    @Test
    fun encodesExactlyTwentyEightBytesAndRoundTripsFields() {
        val original = GroupLocationPayload(
            latitude = 60.1699,
            longitude = 24.9384,
            speedKmh = 47.5f,
            batteryPercent = 83,
            timestampEpochMillis = 1_767_000_000_123L
        )

        val encoded = GroupLocationPayloadCodec.encode(original)

        assertEquals(28, encoded.size)
        val decoded = GroupLocationPayloadCodec.decode(encoded)
        assertEquals(original.latitude, decoded.latitude, 0.0)
        assertEquals(original.longitude, decoded.longitude, 0.0)
        assertEquals(original.speedKmh, decoded.speedKmh, 0.0f)
        assertEquals(83, decoded.batteryPercentUnsigned)
        assertEquals(original.timestampEpochMillis, decoded.timestampEpochMillis)
    }

    @Test
    fun rejectsIncorrectLengthAndInvalidCoordinates() {
        assertThrows(IllegalArgumentException::class.java) {
            GroupLocationPayloadCodec.decode(ByteArray(29))
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroupLocationPayload(91.0, 0.0, 0f, 50, 1L)
        }
    }
}
