package com.volnamesh.app.domain.mesh

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GroupLocationPayload(
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Float,
    val batteryPercent: Byte,
    val timestampEpochMillis: Long
) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
        require(speedKmh.isFinite() && speedKmh >= 0f)
        require((batteryPercent.toInt() and 0xff) in 0..100)
        require(timestampEpochMillis in 0..((1L shl 56) - 1L))
    }

    val batteryPercentUnsigned: Int get() = batteryPercent.toInt() and 0xff
}

/**
 * Exactly 28 bytes. The field widths requested (8+8+4+1+8) total 29 bytes,
 * so the epoch-millisecond timestamp is encoded as an unsigned 56-bit integer.
 * This safely spans the Android epoch-millis range for many centuries.
 */
object GroupLocationPayloadCodec {
    const val ENCODED_SIZE = 28
    private const val TIMESTAMP_BYTES = 7
    private const val MAX_TIMESTAMP_56 = (1L shl 56) - 1L

    fun encode(payload: GroupLocationPayload): ByteArray {
        val buffer = ByteBuffer.allocate(ENCODED_SIZE).order(ByteOrder.BIG_ENDIAN)
        buffer.putDouble(payload.latitude)
        buffer.putDouble(payload.longitude)
        buffer.putFloat(payload.speedKmh)
        buffer.put(payload.batteryPercent)
        var timestamp = payload.timestampEpochMillis
        for (shift in 48 downTo 0 step 8) {
            buffer.put(((timestamp ushr shift) and 0xff).toByte())
        }
        return buffer.array()
    }

    fun decode(bytes: ByteArray): GroupLocationPayload {
        require(bytes.size == ENCODED_SIZE) { "GROUP_LOCATION payload must be exactly 28 bytes" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val latitude = buffer.double
        val longitude = buffer.double
        val speed = buffer.float
        val battery = buffer.get()
        var timestamp = 0L
        repeat(TIMESTAMP_BYTES) {
            timestamp = (timestamp shl 8) or (buffer.get().toLong() and 0xffL)
        }
        return GroupLocationPayload(latitude, longitude, speed, battery, timestamp)
    }
}
