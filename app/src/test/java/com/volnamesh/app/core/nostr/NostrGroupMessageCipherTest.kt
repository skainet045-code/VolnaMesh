package com.volnamesh.app.core.nostr

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NostrGroupMessageCipherTest {
    private val key = ByteArray(32) { it.toByte() }
    private val groupId = "a".repeat(64)
    private val rosterHash = "b".repeat(64)

    @Test
    fun encryptsAndDecryptsUtf8Payload() {
        val payload = NostrGroupMessageCipher.encrypt("Привет, группа 👋", key, groupId, 3L, rosterHash)
        assertEquals("Привет, группа 👋", NostrGroupMessageCipher.decrypt(payload, key, groupId, 3L, rosterHash))
        assertNotEquals("Привет, группа 👋", payload)
    }

    @Test
    fun contextExposesOnlyValidatedEnvelopeMetadata() {
        val payload = NostrGroupMessageCipher.encrypt("secret", key, groupId, 7L, rosterHash)
        assertEquals(
            NostrGroupMessageCipher.Context(groupId, 7L, rosterHash),
            NostrGroupMessageCipher.context(payload)
        )
        assertEquals(null, NostrGroupMessageCipher.context("{}"))
        val malformed = JSONObject(payload).put("epoch", -1L).toString()
        assertEquals(null, NostrGroupMessageCipher.context(malformed))
    }

    @Test
    fun eachEncryptionUsesFreshNonce() {
        val first = JSONObject(NostrGroupMessageCipher.encrypt("same", key, groupId, 1L, rosterHash))
        val second = JSONObject(NostrGroupMessageCipher.encrypt("same", key, groupId, 1L, rosterHash))
        assertNotEquals(first.getString("nonce"), second.getString("nonce"))
    }

    @Test
    fun rejectsWrongKeyAndContext() {
        val payload = NostrGroupMessageCipher.encrypt("secret", key, groupId, 2L, rosterHash)
        assertThrows(Exception::class.java) {
            NostrGroupMessageCipher.decrypt(payload, ByteArray(32) { 9 }, groupId, 2L, rosterHash)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NostrGroupMessageCipher.decrypt(payload, key, "c".repeat(64), 2L, rosterHash)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NostrGroupMessageCipher.decrypt(payload, key, groupId, 3L, rosterHash)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NostrGroupMessageCipher.decrypt(payload, key, groupId, 2L, "d".repeat(64))
        }
    }

    @Test
    fun rejectsModifiedCiphertextAndMalformedEnvelope() {
        val payload = NostrGroupMessageCipher.encrypt("secret", key, groupId, 2L, rosterHash)
        val json = JSONObject(payload)
        val bytes = Base64.getDecoder().decode(json.getString("ciphertext"))
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        json.put("ciphertext", Base64.getEncoder().encodeToString(bytes))
        assertThrows(Exception::class.java) {
            NostrGroupMessageCipher.decrypt(json.toString(), key, groupId, 2L, rosterHash)
        }
        assertThrows(Exception::class.java) {
            NostrGroupMessageCipher.decrypt("{}", key, groupId, 2L, rosterHash)
        }
    }

    @Test
    fun rejectsInvalidKeyAndOversizedPlaintext() {
        assertThrows(IllegalArgumentException::class.java) {
            NostrGroupMessageCipher.encrypt("x", ByteArray(16), groupId, 1L, rosterHash)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NostrGroupMessageCipher.encrypt("x".repeat(16_385), key, groupId, 1L, rosterHash)
        }
    }
}
