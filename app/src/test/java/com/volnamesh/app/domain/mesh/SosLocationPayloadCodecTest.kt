package com.volnamesh.app.domain.mesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SosLocationPayloadCodecTest {
    @Test
    fun roundTripPreservesCoordinatesAccuracyAndTimestamp() {
        val payload = SosLocationPayload(
            latitude = 50.8503,
            longitude = 4.3517,
            accuracyMeters = 4.5f,
            createdAtEpochMillis = 1_798_000_000_000L
        )
        val decoded = SosLocationPayloadCodec.decode(SosLocationPayloadCodec.encode(payload))
        assertEquals(payload.latitude, decoded.latitude, 0.0000001)
        assertEquals(payload.longitude, decoded.longitude, 0.0000001)
        assertEquals(payload.accuracyMeters, decoded.accuracyMeters, 0f)
        assertEquals(payload.createdAtEpochMillis, decoded.createdAtEpochMillis)
    }

    @Test
    fun encodedPayloadHasFixedVersionedLength() {
        val bytes = SosLocationPayloadCodec.encode(SosLocationPayload(0.0, 0.0, 0f, 1L))
        assertEquals(SosLocationPayloadCodec.ENCODED_BYTES, bytes.size)
        assertArrayEquals(bytes, SosLocationPayloadCodec.encode(SosLocationPayloadCodec.decode(bytes)))
    }

    @Test
    fun decoderRejectsCorruptHeaderAndTrailingBytes() {
        val encoded = SosLocationPayloadCodec.encode(SosLocationPayload(0.0, 0.0, 1f, 10L))
        encoded[0] = 0
        assertThrows(IllegalArgumentException::class.java) {
            SosLocationPayloadCodec.decode(encoded)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SosLocationPayloadCodec.decode(encoded + byteArrayOf(0))
        }
    }

    @Test
    fun encoderRejectsInvalidCoordinatesAndAccuracy() {
        assertThrows(IllegalArgumentException::class.java) {
            SosLocationPayloadCodec.encode(SosLocationPayload(91.0, 0.0, 1f, 10L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SosLocationPayloadCodec.encode(SosLocationPayload(0.0, 181.0, 1f, 10L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SosLocationPayloadCodec.encode(SosLocationPayload(0.0, 0.0, Float.NaN, 10L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SosLocationPayloadCodec.encode(SosLocationPayload(0.0, 0.0, 1f, 0L))
        }
    }
}
