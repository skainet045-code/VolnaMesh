package com.volnamesh.app.core.nostr

import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.ChaCha7539Engine
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * NIP-44 v2 payload encryption. Callers must validate the enclosing NIP-01
 * event signature before decrypting its content.
 */
@Singleton
class NostrNip44 @Inject constructor() {
    private val random = SecureRandom()

    fun conversationKey(secretKey32: ByteArray, peerPublicKeyX32: ByteArray): ByteArray {
        require(secretKey32.size == 32) { "Private key must be 32 bytes" }
        require(peerPublicKeyX32.size == 32) { "Peer public key must be 32 bytes" }
        val curve = SECNamedCurves.getByName("secp256k1")
        val order = curve.n
        val scalar = java.math.BigInteger(1, secretKey32)
        require(scalar.signum() > 0 && scalar < order) { "Private key is out of range" }
        val localPoint = curve.g.multiply(scalar).normalize()
        val normalizedScalar = if (localPoint.affineYCoord.toBigInteger().testBit(0)) {
            order.subtract(scalar)
        } else {
            scalar
        }
        val compressedEvenPoint = byteArrayOf(0x02) + peerPublicKeyX32
        val peerPoint = curve.curve.decodePoint(compressedEvenPoint).normalize()
        require(!peerPoint.isInfinity) { "Peer public key is invalid" }
        val sharedPoint = peerPoint.multiply(normalizedScalar).normalize()
        require(!sharedPoint.isInfinity) { "ECDH shared point is invalid" }
        val sharedX = toBytes32(sharedPoint.affineXCoord.toBigInteger())
        return hkdfExtract(sharedX, "nip44-v2".toByteArray(Charsets.UTF_8))
    }

    fun encrypt(plaintext: String, conversationKey32: ByteArray): String =
        encrypt(plaintext, conversationKey32, ByteArray(32).also(random::nextBytes))

    /** Deterministic nonce overload is exposed for interoperability tests. */
    fun encrypt(plaintext: String, conversationKey32: ByteArray, nonce32: ByteArray): String {
        require(conversationKey32.size == 32) { "Conversation key must be 32 bytes" }
        require(nonce32.size == 32) { "Nonce must be 32 bytes" }
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        require(plainBytes.size in 1..MAX_PLAINTEXT_BYTES) { "Invalid NIP-44 plaintext length" }
        val padded = pad(plainBytes)
        val keys = messageKeys(conversationKey32, nonce32)
        val ciphertext = chacha20(keys.copyOfRange(0, 32), keys.copyOfRange(32, 44), padded)
        val mac = hmacSha256(keys.copyOfRange(44, 76), nonce32 + ciphertext)
        val raw = byteArrayOf(VERSION) + nonce32 + ciphertext + mac
        return Base64.getEncoder().encodeToString(raw)
    }

    fun decrypt(payload: String, conversationKey32: ByteArray): String {
        require(conversationKey32.size == 32) { "Conversation key must be 32 bytes" }
        require(payload.length in MIN_BASE64_LENGTH..MAX_BASE64_LENGTH) { "Invalid NIP-44 payload size" }
        require(payload[0] != '#') { "Unsupported NIP-44 encoding" }
        val decoded = try {
            Base64.getDecoder().decode(payload)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid NIP-44 base64 payload", error)
        }
        require(decoded.size >= MIN_RAW_LENGTH) { "Invalid NIP-44 payload size" }
        require(decoded[0] == VERSION) { "Unsupported NIP-44 version: ${decoded[0].toInt() and 0xff}" }
        val nonce = decoded.copyOfRange(1, 33)
        val ciphertext = decoded.copyOfRange(33, decoded.size - 32)
        val suppliedMac = decoded.copyOfRange(decoded.size - 32, decoded.size)
        require(ciphertext.size <= MAX_PADDED_BYTES + 6) { "NIP-44 payload exceeds app limit" }

        val keys = messageKeys(conversationKey32, nonce)
        val expectedMac = hmacSha256(keys.copyOfRange(44, 76), nonce + ciphertext)
        require(MessageDigest.isEqual(expectedMac, suppliedMac)) { "NIP-44 authentication failed" }

        val padded = chacha20(keys.copyOfRange(0, 32), keys.copyOfRange(32, 44), ciphertext)
        val plain = unpad(padded)
        return Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(plain))
            .toString()
    }

    private fun pad(plaintext: ByteArray): ByteArray {
        val length = plaintext.size
        val prefix = if (length >= EXTENDED_PREFIX_THRESHOLD) {
            ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN).putShort(0).putInt(length).array()
        } else {
            ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(length.toShort()).array()
        }
        val result = ByteArray(prefix.size + calcPaddedLength(length))
        prefix.copyInto(result)
        plaintext.copyInto(result, prefix.size)
        return result
    }

    private fun unpad(padded: ByteArray): ByteArray {
        require(padded.size >= 34) { "Invalid NIP-44 padding" }
        val first = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        val prefixLength: Int
        val plainLength: Long
        if (first == 0) {
            require(padded.size >= 6) { "Invalid extended NIP-44 prefix" }
            prefixLength = 6
            plainLength = ByteBuffer.wrap(padded, 2, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xffff_ffffL
            require(plainLength >= EXTENDED_PREFIX_THRESHOLD.toLong()) { "Invalid extended NIP-44 length" }
        } else {
            prefixLength = 2
            plainLength = first.toLong()
        }
        require(plainLength in 1..MAX_PLAINTEXT_BYTES.toLong()) { "Invalid NIP-44 plaintext length" }
        require(padded.size == prefixLength + calcPaddedLength(plainLength.toInt())) { "Invalid NIP-44 padding length" }
        val end = prefixLength + plainLength.toInt()
        require((end until padded.size).all { padded[it] == 0.toByte() }) { "Invalid NIP-44 padding bytes" }
        return padded.copyOfRange(prefixLength, end)
    }

    private fun calcPaddedLength(length: Int): Int {
        require(length in 1..MAX_PLAINTEXT_BYTES)
        if (length <= 32) return 32
        val nextPower = Integer.highestOneBit(length - 1).toLong() shl 1
        val chunk = if (nextPower <= 256L) 32L else nextPower / 8L
        val padded = chunk * (((length - 1L) / chunk) + 1L)
        require(padded <= MAX_PADDED_BYTES.toLong())
        return padded.toInt()
    }

    private fun messageKeys(conversationKey: ByteArray, nonce: ByteArray): ByteArray {
        require(conversationKey.size == 32 && nonce.size == 32)
        return hkdfExpand(conversationKey, nonce, 76)
    }

    private fun hkdfExtract(ikm: ByteArray, salt: ByteArray): ByteArray {
        val mac = HMac(SHA256Digest())
        mac.init(KeyParameter(salt))
        mac.update(ikm, 0, ikm.size)
        return ByteArray(32).also { mac.doFinal(it, 0) }
    }

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val generator = HKDFBytesGenerator(SHA256Digest())
        generator.init(HKDFParameters.skipExtractParameters(prk, info))
        return ByteArray(length).also { generator.generateBytes(it, 0, length) }
    }

    private fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val mac = HMac(SHA256Digest())
        mac.init(KeyParameter(key))
        mac.update(message, 0, message.size)
        return ByteArray(32).also { mac.doFinal(it, 0) }
    }

    private fun chacha20(key: ByteArray, nonce: ByteArray, input: ByteArray): ByteArray {
        val cipher = ChaCha7539Engine()
        cipher.init(true, ParametersWithIV(KeyParameter(key), nonce))
        return ByteArray(input.size).also { cipher.processBytes(input, 0, input.size, it, 0) }
    }

    private fun toBytes32(value: java.math.BigInteger): ByteArray {
        val encoded = value.toByteArray()
        val unsigned = if (encoded.size == 33 && encoded[0] == 0.toByte()) encoded.copyOfRange(1, 33) else encoded
        require(unsigned.size <= 32)
        return ByteArray(32).also { unsigned.copyInto(it, 32 - unsigned.size) }
    }

    private companion object {
        const val VERSION: Byte = 2
        const val EXTENDED_PREFIX_THRESHOLD = 65_536
        const val MAX_PLAINTEXT_BYTES = 1_048_576
        const val MAX_PADDED_BYTES = 1_048_576
        const val MIN_RAW_LENGTH = 99
        const val MIN_BASE64_LENGTH = 132
        const val MAX_BASE64_LENGTH = 1_400_000
    }
}
