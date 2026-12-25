package com.volnamesh.app.domain.sos

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Bounded, versioned binary encoding for SOS location payloads.
 *
 * The returned bytes are plaintext and must be wrapped with MeshPacketEncryption.
 */
object SosPayloadCodec {
    private const val MAGIC = 0x564D534F // "VMSO"
    private const val VERSION = 1
    private const val HEADER_BYTES = 4 + 1 + 8 + 8 + 8 + 2
    private const val MAX_CALL_SIGN_BYTES = 32
    private const val MIN_PAYLOAD_BYTES = HEADER_BYTES + 1
    private const val MAX_PAYLOAD_BYTES = HEADER_BYTES + MAX_CALL_SIGN_BYTES

    fun encode(payload: SosPayload): ByteArray {
        validate(payload)
        val callSignBytes = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(java.nio.CharBuffer.wrap(payload.callSign))
        require(callSignBytes.remaining() in 1..MAX_CALL_SIGN_BYTES) {
            "Call sign must contain 1..$MAX_CALL_SIGN_BYTES UTF-8 bytes"
        }
        val callSign = ByteArray(callSignBytes.remaining()).also(callSignBytes::get)
        return ByteBuffer.allocate(HEADER_BYTES + callSign.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .put(VERSION.toByte())
            .putLong(payload.timestampEpochMillis)
            .putDouble(payload.latitude)
            .putDouble(payload.longitude)
            .putShort(callSign.size.toShort())
            .put(callSign)
            .array()
    }

    fun decode(bytes: ByteArray): SosPayload {
        require(bytes.size in MIN_PAYLOAD_BYTES..MAX_PAYLOAD_BYTES) {
            "Invalid SOS payload size"
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == MAGIC) { "Invalid SOS payload magic" }
        require((buffer.get().toInt() and 0xFF) == VERSION) {
            "Unsupported SOS payload version"
        }

        val timestamp = buffer.long
        val latitude = buffer.double
        val longitude = buffer.double
        val callSignLength = buffer.short.toInt() and 0xFFFF
        require(callSignLength in 1..MAX_CALL_SIGN_BYTES) { "Invalid call sign length" }
        require(buffer.remaining() == callSignLength) {
            "SOS payload length mismatch or trailing bytes"
        }

        val callSignBytes = ByteArray(callSignLength).also(buffer::get)
        val callSign = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(callSignBytes))
            .toString()

        val payload = SosPayload(timestamp, latitude, longitude, callSign)
        validate(payload)
        return payload
    }

    private fun validate(payload: SosPayload) {
        require(payload.timestampEpochMillis >= 0L) { "SOS timestamp must be non-negative" }
        require(payload.latitude.isFinite() && payload.latitude in -90.0..90.0) {
            "SOS latitude must be between -90 and 90 degrees"
        }
        require(payload.longitude.isFinite() && payload.longitude in -180.0..180.0) {
            "SOS longitude must be between -180 and 180 degrees"
        }
        require(payload.callSign.isNotBlank()) { "SOS call sign must not be blank" }
        require(payload.callSign.all { it.isLetterOrDigit() || it in " -_" }) {
            "SOS call sign contains unsupported characters"
        }
    }
}
