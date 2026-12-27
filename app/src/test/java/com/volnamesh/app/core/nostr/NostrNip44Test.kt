package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NostrNip44Test {
    private val nip44 = NostrNip44()

    @Test
    fun conversationKeyMatchesOfficialVectorAndIsSymmetric() {
        val secret1 = hex("0000000000000000000000000000000000000000000000000000000000000001")
        val secret2 = hex("0000000000000000000000000000000000000000000000000000000000000002")
        val pub1 = NostrSchnorr.publicKey(secret1)
        val pub2 = NostrSchnorr.publicKey(secret2)

        val fromOne = nip44.conversationKey(secret1, pub2)
        val fromTwo = nip44.conversationKey(secret2, pub1)

        assertEquals(
            "c41c775356fd92eadc63ff5a0dc1da211b268cbea22316767095b2871ea1412d",
            fromOne.toHex()
        )
        assertEquals(fromOne.toHex(), fromTwo.toHex())
    }

    @Test
    fun conversationKeyIsSymmetricWhenLocalBip340SecretNeedsNormalization() {
        val secretWithOddPublicY = ByteArray(32).also { it[31] = 6 }
        val peerSecret = ByteArray(32).also { it[31] = 7 }
        val localPublic = NostrSchnorr.publicKey(secretWithOddPublicY)
        val peerPublic = NostrSchnorr.publicKey(peerSecret)

        val left = nip44.conversationKey(secretWithOddPublicY, peerPublic)
        val right = nip44.conversationKey(peerSecret, localPublic)

        assertEquals(left.toHex(), right.toHex())
    }

    @Test
    fun encryptionMatchesOfficialNip44Vector() {
        val conversationKey = hex("c41c775356fd92eadc63ff5a0dc1da211b268cbea22316767095b2871ea1412d")
        val nonce = hex("0000000000000000000000000000000000000000000000000000000000000001")
        val payload = nip44.encrypt("a", conversationKey, nonce)

        assertEquals(
            "AgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABee0G5VSK0/9YypIObAtDKfYEAjD35uVkHyB0F4DwrcNaCXlCWZKaArsGrY6M9wnuTMxWfp1RTN9Xga8no+kF5Vsb",
            payload
        )
        assertEquals("a", nip44.decrypt(payload, conversationKey))
    }

    @Test
    fun tamperedMacAndUnsupportedVersionAreRejected() {
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(32) { (it + 1).toByte() }
        val payload = nip44.encrypt("secret", key, nonce)
        val decoded = java.util.Base64.getDecoder().decode(payload)
        decoded[decoded.lastIndex] = (decoded.last().toInt() xor 1).toByte()
        val tampered = java.util.Base64.getEncoder().encodeToString(decoded)

        assertThrows(IllegalArgumentException::class.java) { nip44.decrypt(tampered, key) }
        assertThrows(IllegalArgumentException::class.java) {
            nip44.decrypt("#future", key)
        }
    }

    @Test
    fun rejectsEmptyPlaintextAndRoundTripsPaddingBoundaries() {
        val key = ByteArray(32) { (it * 3).toByte() }
        val nonce = ByteArray(32) { (it * 7).toByte() }
        assertThrows(IllegalArgumentException::class.java) { nip44.encrypt("", key, nonce) }

        listOf(1, 2, 31, 32, 33, 64, 65, 255, 256, 257, 511, 512, 513, 65_535, 65_536, 65_537).forEach { size ->
            val message = "x".repeat(size)
            assertEquals(message, nip44.decrypt(nip44.encrypt(message, key, nonce), key))
        }
    }

    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
