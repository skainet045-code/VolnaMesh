package com.volnamesh.app.domain.sos

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SosPayloadCodecTest {
    @Test
    fun roundTripPreservesCoordinatesTimestampAndCallSign() {
        val original = SosPayload(
            timestampEpochMillis = 1_798_000_000_000L,
            latitude = 50.8503,
            longitude = 4.3517,
            callSign = "ALPHA-7"
        )

        val decoded = SosPayloadCodec.decode(SosPayloadCodec.encode(original))

        assertEquals(original, decoded)
    }

    @Test
    fun rejectsCoordinatesOutsideEarthBounds() {
        val invalid = SosPayload(
            timestampEpochMillis = 1L,
            latitude = 91.0,
            longitude = 4.0,
            callSign = "ALPHA"
        )

        assertThrows(IllegalArgumentException::class.java) {
            SosPayloadCodec.encode(invalid)
        }
    }

    @Test
    fun rejectsTruncatedAndTrailingPayloadBytes() {
        val original = SosPayload(
            timestampEpochMillis = 2L,
            latitude = 0.0,
            longitude = 0.0,
            callSign = "SOS"
        )
        val encoded = SosPayloadCodec.encode(original)

        assertThrows(IllegalArgumentException::class.java) {
            SosPayloadCodec.decode(encoded.copyOf(encoded.size - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SosPayloadCodec.decode(encoded + byteArrayOf(0))
        }
    }

    @Test
    fun rejectsInvalidHeader() {
        val encoded = SosPayloadCodec.encode(
            SosPayload(3L, 10.0, 20.0, "HELP")
        )
        val corrupted = encoded.copyOf().apply { this[0] = (this[0].toInt() xor 0x7f).toByte() }

        assertThrows(IllegalArgumentException::class.java) {
            SosPayloadCodec.decode(corrupted)
        }
    }
}
