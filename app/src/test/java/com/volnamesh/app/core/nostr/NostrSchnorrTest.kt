package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NostrSchnorrTest {
    @Test
    fun derivesKnownBip340XOnlyPublicKeyForSecretScalarThree() {
        val secret = ByteArray(32).also { it[31] = 3 }
        assertEquals(
            "f9308a019258c31049344f85f89d5229b531c845836f99b08601f113bce036f9",
            NostrSchnorr.publicKey(secret).joinToString("") { "%02x".format(it) }
        )
    }

    @Test
    fun signaturesVerifyAndRejectModifiedMessages() {
        val secret = ByteArray(32).also { it[31] = 3 }
        val publicKey = NostrSchnorr.publicKey(secret)
        val message = ByteArray(32) { it.toByte() }
        val signature = NostrSchnorr.sign(message, secret, ByteArray(32))

        assertTrue(NostrSchnorr.verify(message, signature, publicKey))
        assertFalse(NostrSchnorr.verify(ByteArray(32) { (it + 1).toByte() }, signature, publicKey))
    }

    @Test
    fun validatesXOnlyPublicKeysAsCurvePoints() {
        val valid = NostrSchnorr.publicKey(ByteArray(32).also { it[31] = 3 })
        assertTrue(NostrSchnorr.isValidPublicKey(valid))
        assertFalse(NostrSchnorr.isValidPublicKey(ByteArray(32) { 0xff.toByte() }))
        assertFalse(NostrSchnorr.isValidPublicKey(ByteArray(31)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroSecretScalar() {
        NostrSchnorr.publicKey(ByteArray(32))
    }
}
