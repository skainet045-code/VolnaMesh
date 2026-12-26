package com.volnamesh.app.domain.mesh

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID

/** Authenticated identity announcement for the experimental BLE protocol v2. */
data class BleIdentityHello(
    val fullNodeId: String,
    val encodedPublicKey: ByteArray,
    val nonce: ByteArray
) {
    init {
        require(fullNodeId.matches(Regex("[a-f0-9]{32}")))
        require(encodedPublicKey.size in 1..MAX_PUBLIC_KEY_BYTES)
        require(nonce.size == NONCE_BYTES)
    }

    companion object {
        const val NONCE_BYTES = 32
        const val MAX_PUBLIC_KEY_BYTES = 256
    }
}

enum class BleHandshakeRole(val wireValue: Int) {
    INITIATOR(1),
    RESPONDER(2);

    companion object {
        fun fromWire(value: Int): BleHandshakeRole =
            values().firstOrNull { it.wireValue == value }
                ?: throw IllegalArgumentException("Invalid BLE handshake role")
    }
}

data class BleIdentityProof(
    val role: BleHandshakeRole,
    val signature: ByteArray
) {
    init {
        require(signature.size in 1..MAX_SIGNATURE_BYTES)
    }

    companion object {
        const val MAX_SIGNATURE_BYTES = 80
    }
}

/**
 * Strict hello/proof codecs and transcript authentication for BLE GATT.
 *
 * The caller must generate a new cryptographically-random nonce for each
 * connection, exchange both hellos, verify both proofs, and only then bind the
 * GATT link to the full IDs. This domain helper does not itself manage GATT state.
 */
object BleIdentityHandshakeV2 {
    private const val HELLO_MAGIC = 0x564D4832 // VMH2
    private const val PROOF_MAGIC = 0x564D5032 // VMP2
    private const val VERSION = 2
    private const val DOMAIN = "VolnaMesh:BLE-IDENTITY:v2"
    private const val MAX_HELLO_BYTES = 4 + 1 + 16 + 2 +
        BleIdentityHello.MAX_PUBLIC_KEY_BYTES + BleIdentityHello.NONCE_BYTES
    private const val MIN_HELLO_BYTES = 4 + 1 + 16 + 2 + 1 + BleIdentityHello.NONCE_BYTES
    private const val MAX_PROOF_BYTES = 4 + 1 + 1 + 2 + BleIdentityProof.MAX_SIGNATURE_BYTES
    private const val MIN_PROOF_BYTES = 4 + 1 + 1 + 2 + 1

    fun encodeHello(hello: BleIdentityHello): ByteArray =
        ByteArrayOutputStream().also { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(HELLO_MAGIC)
                data.writeByte(VERSION)
                data.write(hexToBytes(hello.fullNodeId))
                data.writeShort(hello.encodedPublicKey.size)
                data.write(hello.encodedPublicKey)
                data.write(hello.nonce)
            }
        }.toByteArray().also { require(it.size <= MAX_HELLO_BYTES) }

    fun decodeHello(encoded: ByteArray): BleIdentityHello {
        require(encoded.size in MIN_HELLO_BYTES..MAX_HELLO_BYTES) {
            "Invalid BLE identity hello length"
        }
        val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == HELLO_MAGIC) { "Invalid BLE identity hello magic" }
        require((buffer.get().toInt() and 0xff) == VERSION) {
            "Unsupported BLE identity protocol version"
        }
        val nodeId = ByteArray(16).also { buffer.get(it) }.toLowerHex()
        require(buffer.remaining() >= 2 + BleIdentityHello.NONCE_BYTES)
        val keyLength = buffer.short.toInt() and 0xffff
        require(keyLength in 1..BleIdentityHello.MAX_PUBLIC_KEY_BYTES)
        require(buffer.remaining() == keyLength + BleIdentityHello.NONCE_BYTES)
        val publicKey = ByteArray(keyLength).also { buffer.get(it) }
        val nonce = ByteArray(BleIdentityHello.NONCE_BYTES).also { buffer.get(it) }
        return BleIdentityHello(nodeId, publicKey, nonce)
    }

    fun encodeProof(proof: BleIdentityProof): ByteArray =
        ByteArrayOutputStream().also { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(PROOF_MAGIC)
                data.writeByte(VERSION)
                data.writeByte(proof.role.wireValue)
                data.writeShort(proof.signature.size)
                data.write(proof.signature)
            }
        }.toByteArray().also { require(it.size <= MAX_PROOF_BYTES) }

    fun decodeProof(encoded: ByteArray): BleIdentityProof {
        require(encoded.size in MIN_PROOF_BYTES..MAX_PROOF_BYTES) {
            "Invalid BLE identity proof length"
        }
        val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        require(buffer.int == PROOF_MAGIC) { "Invalid BLE identity proof magic" }
        require((buffer.get().toInt() and 0xff) == VERSION) {
            "Unsupported BLE identity proof version"
        }
        val role = BleHandshakeRole.fromWire(buffer.get().toInt() and 0xff)
        val length = buffer.short.toInt() and 0xffff
        require(length in 1..BleIdentityProof.MAX_SIGNATURE_BYTES && length == buffer.remaining())
        return BleIdentityProof(role, ByteArray(length).also { buffer.get(it) })
    }

    fun signingBytes(
        serviceUuid: UUID,
        initiator: BleIdentityHello,
        responder: BleIdentityHello,
        role: BleHandshakeRole
    ): ByteArray {
        require(initiator.fullNodeId != responder.fullNodeId) {
            "A node cannot authenticate a connection to itself"
        }
        return ByteArrayOutputStream().also { output ->
            DataOutputStream(output).use { data ->
                data.write(DOMAIN.toByteArray(Charsets.UTF_8))
                data.writeByte(VERSION)
                data.writeLong(serviceUuid.mostSignificantBits)
                data.writeLong(serviceUuid.leastSignificantBits)
                writeHelloTranscript(data, initiator)
                writeHelloTranscript(data, responder)
                data.writeByte(role.wireValue)
            }
        }.toByteArray()
    }

    fun verifyHello(hello: BleIdentityHello): Boolean = try {
        val fingerprintMatches =
            NodeIdentityFingerprint.fullNodeIdForPublicKey(hello.encodedPublicKey) ==
                hello.fullNodeId
        if (!fingerprintMatches) {
            false
        } else {
            val publicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(hello.encodedPublicKey))
            publicKey is ECPublicKey && isP256(publicKey.params)
        }
    } catch (_: Exception) {
        false
    }

    fun verifyProof(
        proof: BleIdentityProof,
        expectedRole: BleHandshakeRole,
        serviceUuid: UUID,
        initiator: BleIdentityHello,
        responder: BleIdentityHello,
        signerPublicKey: ByteArray
    ): Boolean = try {
        val signerHello = if (expectedRole == BleHandshakeRole.INITIATOR) initiator else responder
        val proofFieldsValid = proof.role == expectedRole &&
            MessageDigest.isEqual(signerHello.encodedPublicKey, signerPublicKey) &&
            verifyHello(signerHello)
        if (!proofFieldsValid) {
            false
        } else {
            val publicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(signerPublicKey))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(signingBytes(serviceUuid, initiator, responder, expectedRole))
            verifier.verify(proof.signature)
        }
    } catch (_: Exception) {
        false
    }

    private fun writeHelloTranscript(data: DataOutputStream, hello: BleIdentityHello) {
        data.write(hexToBytes(hello.fullNodeId))
        data.writeShort(hello.encodedPublicKey.size)
        data.write(hello.encodedPublicKey)
        data.write(hello.nonce)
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
        ByteArray(16) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }

    private fun ByteArray.toLowerHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
