package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NostrEventCodecTest {
    @Test
    fun signedEventCanBeParsedAndVerified() {
        val secret = ByteArray(32).also { it[31] = 3 }
        val publicKey = NostrSchnorr.publicKey(secret).joinToString("") { "%02x".format(it) }
        val tags = listOf(listOf("t", "volna"), listOf("client", "VolnaMesh"))
        val createdAt = 1_700_000_000L
        val json = NostrEventCodec.encodeSigned(
            pubkeyHex = publicKey,
            createdAtSeconds = createdAt,
            kind = 1,
            tags = tags,
            content = "hello"
        ) { eventId -> NostrSchnorr.sign(eventId, secret, ByteArray(32)) }

        val parsed = NostrEventCodec.parseAndVerify(json)
        assertNotNull(parsed)
        assertEquals("hello", parsed?.content)
        assertEquals(publicKey, parsed?.pubkey)
        assertEquals(parsed?.id, NostrEventCodec.eventId(publicKey, createdAt, 1, tags, "hello"))
    }

    @Test
    fun modifiedContentFailsEventIdAndSignatureValidation() {
        val secret = ByteArray(32).also { it[31] = 3 }
        val publicKey = NostrSchnorr.publicKey(secret).joinToString("") { "%02x".format(it) }
        val json = NostrEventCodec.encodeSigned(
            publicKey, 1_700_000_000L, 1, emptyList(), "original"
        ) { eventId -> NostrSchnorr.sign(eventId, secret, ByteArray(32)) }

        assertNull(NostrEventCodec.parseAndVerify(json.replace("original", "modified")))
    }
}
