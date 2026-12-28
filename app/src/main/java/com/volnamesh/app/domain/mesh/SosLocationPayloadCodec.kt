package com.volnamesh.app.domain.mesh

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SosLocationPayload(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val createdAtEpochMillis: Long
)

/** Versioned SOS location payload. Callers must AES-GCM encrypt the encoded bytes. */
object SosLocationPayloadCodec {
    const val ENCODED_BYTES = 33
    private const val MAGIC = 0x564d534f // "VMSO"
    private const val VERSION: Byte = 1
    private const val MAX_ACCURACY_METERS = 50_000f

    fun encode(payload: SosLocationPayload): ByteArray {
        validate(payload)
        return ByteBuffer.allocate(ENCODED_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .put(VERSION)
            .putDouble(payload.latitude)
            .putDouble(payload.longitude)
            .putFloat(payload.accuracyMeters)
            .putLong(payload.createdAtEpochMillis)
            .array()
    }

    fun decode(encoded: ByteArray): SosLocationPayload {
        require(encoded.size == ENCODED_BYTES) { "Invalid SOS payload length" }
        val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == MAGIC) { "Invalid SOS payload magic" }
        require(buffer.get() == VERSION) { "Unsupported SOS payload version" }
        val payload = SosLocationPayload(
            latitude = buffer.double,
            longitude = buffer.double,
            accuracyMeters = buffer.float,
            createdAtEpochMillis = buffer.long
        )
        validate(payload)
        return payload
    }

    private fun validate(payload: SosLocationPayload) {
        require(payload.latitude.isFinite() && payload.latitude in -90.0..90.0) {
            "SOS latitude must be between -90 and 90 degrees"
        }
        require(payload.longitude.isFinite() && payload.longitude in -180.0..180.0) {
            "SOS longitude must be between -180 and 180 degrees"
        }
        require(payload.accuracyMeters.isFinite() &&
            payload.accuracyMeters in 0f..MAX_ACCURACY_METERS
        ) { "Invalid SOS location accuracy" }
        require(payload.createdAtEpochMillis > 0) { "Invalid SOS timestamp" }
    }
}
