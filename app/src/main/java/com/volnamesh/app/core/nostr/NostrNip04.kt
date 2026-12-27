package com.volnamesh.app.core.nostr

import org.bouncycastle.asn1.sec.SECNamedCurves
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Legacy NIP-04 compatibility only. NIP-04 is unauthenticated AES-CBC and
 * leaks sender/recipient metadata; prefer NIP-17 for all new messages.
 */
@Singleton
class NostrNip04 @Inject constructor() {
    private val random = SecureRandom()

    fun decrypt(payload: String, secretKey32: ByteArray, peerPublicKeyX32: ByteArray): String {
        require(payload.length in 1..MAX_PAYLOAD_CHARS) { "Invalid NIP-04 payload size" }
        val separator = payload.indexOf("?iv=")
        require(separator > 0 && separator == payload.lastIndexOf("?iv=")) { "Invalid NIP-04 payload format" }
        val ciphertext = decodeBase64(payload.substring(0, separator))
        val iv = decodeBase64(payload.substring(separator + IV_PARAMETER.length))
        require(ciphertext.isNotEmpty() && ciphertext.size % BLOCK_BYTES == 0) { "Invalid NIP-04 ciphertext length" }
        require(iv.size == BLOCK_BYTES) { "NIP-04 IV must be 16 bytes" }
        val key = sharedSecretX(secretKey32, peerPublicKeyX32)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val plaintext = cipher.doFinal(ciphertext)
        return Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(plaintext))
            .toString()
    }

    /** Deterministic-IV overload is intended for protocol tests. */
    fun encrypt(plaintext: String, secretKey32: ByteArray, peerPublicKeyX32: ByteArray, iv16: ByteArray): String {
        require(plaintext.isNotEmpty()) { "NIP-04 plaintext cannot be empty" }
        require(plaintext.toByteArray(Charsets.UTF_8).size <= MAX_PLAINTEXT_BYTES) { "NIP-04 plaintext is too large" }
        require(iv16.size == BLOCK_BYTES) { "NIP-04 IV must be 16 bytes" }
        val key = sharedSecretX(secretKey32, peerPublicKeyX32)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv16))
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted) + IV_PARAMETER +
            Base64.getEncoder().encodeToString(iv16)
    }

    fun encrypt(plaintext: String, secretKey32: ByteArray, peerPublicKeyX32: ByteArray): String =
        encrypt(plaintext, secretKey32, peerPublicKeyX32, ByteArray(BLOCK_BYTES).also(random::nextBytes))

    private fun sharedSecretX(secretKey32: ByteArray, peerPublicKeyX32: ByteArray): ByteArray {
        require(secretKey32.size == 32) { "Private key must be 32 bytes" }
        require(peerPublicKeyX32.size == 32) { "Peer public key must be 32 bytes" }
        val curve = SECNamedCurves.getByName("secp256k1")
        val scalar = java.math.BigInteger(1, secretKey32)
        require(scalar.signum() > 0 && scalar < curve.n) { "Private key is out of range" }
        val peer = curve.curve.decodePoint(byteArrayOf(0x02) + peerPublicKeyX32).normalize()
        require(!peer.isInfinity) { "Peer public key is invalid" }
        val shared = peer.multiply(scalar).normalize()
        require(!shared.isInfinity) { "ECDH shared point is invalid" }
        val encoded = shared.affineXCoord.toBigInteger().toByteArray()
        val unsigned = if (encoded.size == 33 && encoded[0] == 0.toByte()) encoded.copyOfRange(1, 33) else encoded
        require(unsigned.size <= 32)
        return ByteArray(32).also { unsigned.copyInto(it, 32 - unsigned.size) }
    }

    private fun decodeBase64(value: String): ByteArray = try {
        Base64.getDecoder().decode(value)
    } catch (error: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid NIP-04 base64", error)
    }

    private companion object {
        const val TRANSFORMATION = "AES/CBC/PKCS5Padding"
        const val IV_PARAMETER = "?iv="
        const val BLOCK_BYTES = 16
        const val MAX_PLAINTEXT_BYTES = 1_048_576
        const val MAX_PAYLOAD_CHARS = 1_500_000
    }
}
