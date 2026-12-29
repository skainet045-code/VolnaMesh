package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class NostrGroupEpochKeyCodecTest {
    private val creator = "1".repeat(64)
    private val recipient = "2".repeat(64)
    private val group = "3".repeat(64)
    private val rosterHash = "4".repeat(64)
    private val key = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="

    private fun envelope() = NostrGroupEpochKeyEnvelope(
        groupId = group,
        creatorPubkey = creator,
        recipientPubkey = recipient,
        epoch = 7L,
        rosterHash = rosterHash,
        keyBase64 = key,
        createdAtSeconds = 1_800_000_000L
    )

    @Test
    fun roundTripRequiresAuthenticatedCreatorAndExactRecipientEpochAndRoster() {
        val encoded = NostrGroupEpochKeyCodec.encode(envelope())
        val decoded = NostrGroupEpochKeyCodec.decode(
            encoded, creator, recipient, group, 7L, rosterHash
        )
        assertNotNull(decoded)
        assertEquals(7L, decoded?.epoch)
        assertNull(NostrGroupEpochKeyCodec.decode(encoded, "5".repeat(64), recipient, group, 7L, rosterHash))
        assertNull(NostrGroupEpochKeyCodec.decode(encoded, creator, "6".repeat(64), group, 7L, rosterHash))
        assertNull(NostrGroupEpochKeyCodec.decode(encoded, creator, recipient, group, 6L, rosterHash))
        assertNull(NostrGroupEpochKeyCodec.decode(encoded, creator, recipient, group, 7L, "5".repeat(64)))
    }

    @Test
    fun rejectsMalformedOrNon256BitKeys() {
        val malformed = envelope().copy(keyBase64 = "not-base64!")
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NostrGroupEpochKeyCodec.encode(malformed)
        }
        val short = envelope().copy(keyBase64 = "AQID")
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NostrGroupEpochKeyCodec.encode(short)
        }
    }

    @Test
    fun rejectsSelfDistributionAndInvalidEpoch() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NostrGroupEpochKeyCodec.encode(envelope().copy(recipientPubkey = creator))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NostrGroupEpochKeyCodec.encode(envelope().copy(epoch = 0L))
        }
    }
}
