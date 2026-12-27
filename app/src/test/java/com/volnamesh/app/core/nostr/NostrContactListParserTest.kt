package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NostrContactListParserTest {
    private val secret = ByteArray(32).also { it[31] = 3 }
    private val ownPubkey = NostrSchnorr.publicKey(secret).joinToString("") { "%02x".format(it) }
    private val peer = "b".repeat(64)

    @Test
    fun parsesOnlyValidOwnKindThreeContactTags() {
        val tags = listOf(
            listOf("p", peer, "wss://relay.example", "Alice"),
            listOf("client", "VolnaMesh")
        )
        val event = signedContactEvent(tags)
        val parsed = NostrEventCodec.parseAndVerify(event)
        assertNotNull(parsed)

        val contacts = NostrContactListParser.parseVerified(requireNotNull(parsed), ownPubkey)
        assertEquals(1, contacts?.size)
        assertEquals(peer, contacts?.single()?.pubkey)
        assertEquals("wss://relay.example", contacts?.single()?.relayHint)
        assertEquals("Alice", contacts?.single()?.petname)
    }

    @Test
    fun rejectsOtherAuthorsAndMalformedPubkeys() {
        val otherSecret = ByteArray(32).also { it[31] = 4 }
        val otherAuthor = NostrSchnorr.publicKey(otherSecret).joinToString("") { "%02x".format(it) }
        val wrongAuthor = signedContactEvent(
            listOf(listOf("p", peer)),
            author = otherAuthor,
            signingSecret = otherSecret
        )
        assertNull(NostrContactListParser.parseVerified(requireNotNull(NostrEventCodec.parseAndVerify(wrongAuthor)), ownPubkey))

        val malformed = signedContactEvent(listOf(listOf("p", "not-a-pubkey")))
        assertNull(NostrContactListParser.parseVerified(requireNotNull(NostrEventCodec.parseAndVerify(malformed)), ownPubkey))
    }

    @Test
    fun ignoresDuplicateContactPubkeysAfterFirstValidTag() {
        val tags = listOf(
            listOf("p", peer, "wss://relay.example", "First"),
            listOf("p", peer, "wss://other.example", "Second")
        )
        val event = signedContactEvent(tags)
        val contacts = NostrContactListParser.parseVerified(requireNotNull(NostrEventCodec.parseAndVerify(event)), ownPubkey)
        assertEquals(1, contacts?.size)
        assertEquals("First", contacts?.single()?.petname)
    }

    private fun signedContactEvent(
        tags: List<List<String>>,
        author: String = ownPubkey,
        signingSecret: ByteArray = secret
    ): String {
        val createdAt = 1_700_000_000L
        return NostrEventCodec.encodeSigned(
            pubkeyHex = author,
            createdAtSeconds = createdAt,
            kind = 3,
            tags = tags,
            content = ""
        ) { eventId -> NostrSchnorr.sign(eventId, signingSecret, ByteArray(32)) }
    }
}
