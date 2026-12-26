package com.volnamesh.app.domain.mesh

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.UUID

data class SignedSosEnvelope(
    val senderNodeId: String,
    val packetId: UUID,
    val channelId: Int,
    val encodedPublicKey: ByteArray,
    val encodedLocationPayload: ByteArray,
    val signature: ByteArray
) {
    init {
        require(senderNodeId.matches(Regex("[a-f0-9]{16}")))
        require(channelId in 2..99)
        require(encodedPublicKey.isNotEmpty())
        require(encodedLocationPayload.size == SosLocationPayloadCodec.ENCODED_BYTES)
        require(signature.isNotEmpty())
    }
}

/**
 * Signed SOS envelope. The signature binds sender identity, Mesh packet ID, channel,
 * and location/time payload. The public key fingerprint must equal senderNodeId.
 * AES-GCM encrypts the envelope in transit.
 */
object SignedSosEnvelopeCodec {
    private const val MAGIC = 0x564d5331 // "VMS1"
    private const val VERSION: Byte = 1
    private const val DOMAIN = "VolnaMesh:SOS:v1"
    private const val MAX_PUBLIC_KEY_BYTES = 256
    private const val MAX_SIGNATURE_BYTES = 128
    private const val MAX_ENVELOPE_BYTES = 1024
    private const val NODE_ID_BYTES = 8

    fun signingBytes(
        senderNodeId: String,
        packetId: UUID,
        channelId: Int,
        encodedLocationPayload: ByteArray
    ): ByteArray {
        require(senderNodeId.matches(Regex("[a-f0-9]{16}")))
        require(channelId in 2..99)
        require(encodedLocationPayload.size == SosLocationPayloadCodec.ENCODED_BYTES)
        return ByteArrayOutputStream().also { output ->
            DataOutputStream(output).use { data ->
                data.write(DOMAIN.toByteArray(Charsets.UTF_8))
                data.write(senderNodeId.toByteArray(Charsets.US_ASCII))
                data.writeLong(packetId.mostSignificantBits)
                data.writeLong(packetId.leastSignificantBits)
                data.writeInt(channelId)
                data.writeInt(encodedLocationPayload.size)
                data.write(encodedLocationPayload)
            }
        }.toByteArray()
    }

    fun encode(envelope: SignedSosEnvelope): ByteArray {
        require(envelope.encodedPublicKey.size <= MAX_PUBLIC_KEY_BYTES)
        require(envelope.signature.size <= MAX_SIGNATURE_BYTES)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeByte(VERSION.toInt())
            data.write(hexToBytes(envelope.senderNodeId))
            data.writeLong(envelope.packetId.mostSignificantBits)
            data.writeLong(envelope.packetId.leastSignificantBits)
            data.writeShort(envelope.channelId)
            data.writeShort(envelope.encodedPublicKey.size)
            data.write(envelope.encodedPublicKey)
            data.writeShort(envelope.encodedLocationPayload.size)
            data.write(envelope.encodedLocationPayload)
            data.writeShort(envelope.signature.size)
            data.write(envelope.signature)
        }
        return output.toByteArray().also {
            require(it.size <= MAX_ENVELOPE_BYTES) { "Signed SOS envelope is too large" }
        }
    }

    fun decode(encoded: ByteArray): SignedSosEnvelope {
        require(encoded.size in MIN_ENVELOPE_BYTES..MAX_ENVELOPE_BYTES) {
            "Invalid signed SOS envelope length"
        }
        val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == MAGIC) { "Invalid signed SOS envelope magic" }
        require(buffer.get() == VERSION) { "Unsupported signed SOS envelope version" }

        val nodeIdBytes = ByteArray(NODE_ID_BYTES).also { buffer.get(it) }
        val senderNodeId = nodeIdBytes.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
        val packetId = UUID(buffer.long, buffer.long)
        val channelId = buffer.short.toInt() and 0xffff
        require(channelId in 2..99) { "Invalid signed SOS channel ID" }

        require(buffer.remaining() >= 2) { "Missing signed SOS public key length" }
        val publicKeyLength = buffer.short.toInt() and 0xffff
        require(publicKeyLength in 1..MAX_PUBLIC_KEY_BYTES && publicKeyLength <= buffer.remaining()) {
            "Invalid signed SOS public key length"
        }
        val publicKey = ByteArray(publicKeyLength).also { buffer.get(it) }

        require(buffer.remaining() >= 2) { "Missing signed SOS payload length" }
        val payloadLength = buffer.short.toInt() and 0xffff
        require(payloadLength == SosLocationPayloadCodec.ENCODED_BYTES &&
            payloadLength <= buffer.remaining()
        ) { "Invalid signed SOS payload length" }
        val payload = ByteArray(payloadLength).also { buffer.get(it) }

        require(buffer.remaining() >= 2) { "Missing signed SOS signature length" }
        val signatureLength = buffer.short.toInt() and 0xffff
        require(signatureLength in 1..MAX_SIGNATURE_BYTES && signatureLength == buffer.remaining()) {
            "Invalid signed SOS signature length"
        }
        val signature = ByteArray(signatureLength).also { buffer.get(it) }

        return SignedSosEnvelope(senderNodeId, packetId, channelId, publicKey, payload, signature)
    }

    fun verifyAndDecode(
        encoded: ByteArray,
        expectedSenderNodeId: String,
        expectedPacketId: UUID,
        expectedChannelId: Int
    ): SosLocationPayload {
        require(expectedSenderNodeId.matches(Regex("[a-f0-9]{16}")))
        require(expectedChannelId in 2..99)
        val envelope = decode(encoded)
        require(envelope.senderNodeId == expectedSenderNodeId) {
            "SOS sender ID does not match packet sender"
        }
        require(envelope.packetId == expectedPacketId) {
            "SOS signature is bound to a different packet ID"
        }
        require(envelope.channelId == expectedChannelId) {
            "SOS signature is bound to a different channel"
        }
        require(NodeIdentityFingerprint.nodeIdForPublicKey(envelope.encodedPublicKey) ==
            envelope.senderNodeId
        ) { "SOS public key does not match sender ID" }

        val publicKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(envelope.encodedPublicKey))
        require(publicKey is ECPublicKey && isP256(publicKey.params)) {
            "SOS signing key must use the P-256 curve"
        }
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(
            signingBytes(
                envelope.senderNodeId,
                envelope.packetId,
                envelope.channelId,
                envelope.encodedLocationPayload
            )
        )
        require(verifier.verify(envelope.signature)) { "SOS device signature is invalid" }
        return SosLocationPayloadCodec.decode(envelope.encodedLocationPayload)
    }

    private fun isP256(actual: ECParameterSpec): Boolean {
        val expected = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
        return actual.curve == expected.curve &&
            actual.generator == expected.generator &&
            actual.order == expected.order &&
            actual.cofactor == expected.cofactor
    }

    private fun hexToBytes(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private const val MIN_ENVELOPE_BYTES =
        4 + 1 + NODE_ID_BYTES + 16 + 2 + 2 + 1 + 2 + SosLocationPayloadCodec.ENCODED_BYTES + 2 + 1
}
