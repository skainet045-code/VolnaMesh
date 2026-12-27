package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NostrNip04Test {
    private val nip04 = NostrNip04()

    @Test
    fun encryptedPayloadIsCompatibleInBothEcdhDirections() {
        val aliceSecret = ByteArray(32).also { it[31] = 6 }
        val bobSecret = ByteArray(32).also { it[31] = 7 }
        val alicePubkey = NostrSchnorr.publicKey(aliceSecret)
        val bobPubkey = NostrSchnorr.publicKey(bobSecret)
        val iv = ByteArray(16) { it.toByte() }
        val message = "Legacy NIP-04 compatibility — Привет"

        val payload = nip04.encrypt(message, aliceSecret, bobPubkey, iv)

        assertEquals(message, nip04.decrypt(payload, bobSecret, alicePubkey))
        assertEquals(message, nip04.decrypt(
            nip04.encrypt(message, bobSecret, alicePubkey, iv),
            aliceSecret,
            bobPubkey
        ))
    }

    @Test
    fun rejectsMalformedPayloadAndInvalidPeerKey() {
        val secret = ByteArray(32).also { it[31] = 1 }
        assertThrows(IllegalArgumentException::class.java) {
            nip04.decrypt("not-a-nip04-payload", secret, ByteArray(32).also { it[31] = 2 })
        }
        assertThrows(IllegalArgumentException::class.java) {
            nip04.decrypt("YQ==?iv=YQ==", secret, ByteArray(32))
        }
    }
}
