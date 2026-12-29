package com.volnamesh.app.core.nostr

import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.math.ec.ECPoint
import java.math.BigInteger
import java.security.MessageDigest

/** BIP-340 Schnorr primitives for Nostr's x-only secp256k1 identities. */
object NostrSchnorr {
    private val parameters = SECNamedCurves.getByName("secp256k1")
    private val curve = parameters.curve
    private val generator = parameters.g
    private val order = parameters.n

    fun publicKey(secretKey: ByteArray): ByteArray {
        val secret = scalar(secretKey)
        val point = generator.multiply(secret).normalize()
        return toBytes32(point.affineXCoord.toBigInteger())
    }

    fun sign(message32: ByteArray, secretKey: ByteArray, auxiliaryRandom32: ByteArray): ByteArray {
        require(message32.size == 32) { "BIP-340 message must be 32 bytes" }
        require(auxiliaryRandom32.size == 32) { "BIP-340 auxiliary randomness must be 32 bytes" }
        val d0 = scalar(secretKey)
        val publicPoint = generator.multiply(d0).normalize()
        val d = if (publicPoint.affineYCoord.toBigInteger().testBit(0)) order.subtract(d0) else d0
        val publicX = toBytes32(publicPoint.affineXCoord.toBigInteger())
        val auxiliaryHash = taggedHash("BIP0340/aux", auxiliaryRandom32)
        val secretBytes = toBytes32(d)
        val maskedSecret = ByteArray(32) { index -> (secretBytes[index].toInt() xor auxiliaryHash[index].toInt()).toByte() }
        val nonceInput = maskedSecret + publicX + message32
        val nonce = BigInteger(1, taggedHash("BIP0340/nonce", nonceInput)).mod(order)
        require(nonce.signum() != 0) { "BIP-340 nonce is zero" }
        val noncePoint = generator.multiply(nonce).normalize()
        val k = if (noncePoint.affineYCoord.toBigInteger().testBit(0)) order.subtract(nonce) else nonce
        val r = toBytes32(noncePoint.affineXCoord.toBigInteger())
        val challenge = BigInteger(1, taggedHash("BIP0340/challenge", r + publicX + message32)).mod(order)
        val s = k.add(challenge.multiply(d)).mod(order)
        return r + toBytes32(s)
    }

    /** Returns true only when the x-only key lifts to a valid secp256k1 point. */
    fun isValidPublicKey(publicKey32: ByteArray): Boolean {
        if (publicKey32.size != 32) return false
        return runCatching {
            val point = curve.decodePoint(byteArrayOf(0x02) + publicKey32).normalize()
            !point.isInfinity && point.isValid
        }.getOrDefault(false)
    }

    fun verify(message32: ByteArray, signature64: ByteArray, publicKey32: ByteArray): Boolean {
        if (message32.size != 32 || signature64.size != 64 || publicKey32.size != 32) return false
        return runCatching {
            val rBytes = signature64.copyOfRange(0, 32)
            val sBytes = signature64.copyOfRange(32, 64)
            val r = BigInteger(1, rBytes)
            val s = BigInteger(1, sBytes)
            if (r >= curve.field.characteristic || s >= order) return false
            val compressedEvenPoint = byteArrayOf(0x02) + publicKey32
            val publicPoint = curve.decodePoint(compressedEvenPoint).normalize()
            if (publicPoint.isInfinity) return false
            val challenge = BigInteger(
                1,
                taggedHash("BIP0340/challenge", rBytes + publicKey32 + message32)
            ).mod(order)
            val result: ECPoint = generator.multiply(s).subtract(publicPoint.multiply(challenge)).normalize()
            if (result.isInfinity || result.affineYCoord.toBigInteger().testBit(0)) return false
            result.affineXCoord.toBigInteger() == r
        }.getOrDefault(false)
    }

    private fun scalar(bytes: ByteArray): BigInteger {
        require(bytes.size == 32) { "secp256k1 secret key must be 32 bytes" }
        val value = BigInteger(1, bytes)
        require(value.signum() > 0 && value < order) { "secp256k1 secret key is out of range" }
        return value
    }

    private fun taggedHash(tag: String, message: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val tagHash = digest.digest(tag.toByteArray(Charsets.US_ASCII))
        digest.reset()
        digest.update(tagHash)
        digest.update(tagHash)
        return digest.digest(message)
    }

    private fun toBytes32(value: BigInteger): ByteArray {
        val encoded = value.toByteArray()
        val unsigned = if (encoded.size == 33 && encoded[0] == 0.toByte()) encoded.copyOfRange(1, 33) else encoded
        require(unsigned.size <= 32)
        return ByteArray(32).also { unsigned.copyInto(it, 32 - unsigned.size) }
    }
}
