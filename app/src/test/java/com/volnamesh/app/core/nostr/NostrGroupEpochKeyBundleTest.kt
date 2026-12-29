package com.volnamesh.app.core.nostr

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class NostrGroupEpochKeyBundleTest {
    private val creator = "1".repeat(64)
    private val member = "2".repeat(64)
    private val groupId = "a".repeat(64)
    private val roster = NostrGroupRosterSnapshot(
        groupId = groupId,
        title = "Team",
        creatorPubkey = creator,
        revision = 4L,
        members = listOf(NostrGroupRosterMember(member, "MEMBER"), NostrGroupRosterMember(creator, "OWNER"))
    )

    private fun bundle() = NostrGroupEpochKeyBundle(
        roster = roster,
        epochKey = NostrGroupEpochKeyEnvelope(
            groupId = groupId,
            creatorPubkey = creator,
            recipientPubkey = member,
            epoch = roster.revision,
            rosterHash = NostrGroupRosterDigest.compute(roster),
            keyBase64 = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() }),
            createdAtSeconds = 1_700_000_000L
        )
    )

    @Test
    fun roundTripsRosterAndRecipientKeyTogether() {
        val encoded = NostrGroupEpochKeyBundleCodec.encode(bundle())
        val decoded = NostrGroupEpochKeyBundleCodec.decode(encoded, creator, member)
        assertNotNull(decoded)
        assertEquals(roster, decoded?.roster)
        assertEquals(bundle().epochKey, decoded?.epochKey)
    }

    @Test
    fun digestDoesNotDependOnRosterMemberInputOrder() {
        val reversed = roster.copy(members = roster.members.reversed())
        assertEquals(NostrGroupRosterDigest.compute(roster), NostrGroupRosterDigest.compute(reversed))
    }

    @Test
    fun digestChangesWhenMembershipRevisionOrMemberChanges() {
        val changedRevision = roster.copy(revision = roster.revision + 1)
        val changedMembers = roster.copy(members = roster.members + NostrGroupRosterMember("3".repeat(64), "MEMBER"))
        assertNotEquals(NostrGroupRosterDigest.compute(roster), NostrGroupRosterDigest.compute(changedRevision))
        assertNotEquals(NostrGroupRosterDigest.compute(roster), NostrGroupRosterDigest.compute(changedMembers))
    }

    @Test
    fun rejectsWrongAuthenticatedCreatorAndRecipientNotInRoster() {
        val encoded = NostrGroupEpochKeyBundleCodec.encode(bundle())
        assertNull(NostrGroupEpochKeyBundleCodec.decode(encoded, "9".repeat(64), member))
        assertNull(NostrGroupEpochKeyBundleCodec.decode(encoded, creator, "8".repeat(64)))
    }

    @Test
    fun rejectsTamperedRosterOrKeyBinding() {
        val encoded = JSONObject(NostrGroupEpochKeyBundleCodec.encode(bundle()))
        val key = encoded.getJSONObject("epoch_key")
        key.put("roster_hash", "f".repeat(64))
        encoded.put("epoch_key", key)
        assertNull(NostrGroupEpochKeyBundleCodec.decode(encoded.toString(), creator, member))
    }

    @Test
    fun digestUsesUnambiguousEncodingForTitlesContainingDelimiters() {
        val ordinary = roster.copy(title = "Team")
        val delimiterTitle = roster.copy(title = "Team\\n" + creator + "\\n4\\n")
        assertNotEquals(
            NostrGroupRosterDigest.compute(ordinary),
            NostrGroupRosterDigest.compute(delimiterTitle)
        )
    }

    @Test
    fun rejectsKeyForDifferentEpoch() {
        val invalid = bundle().copy(epochKey = bundle().epochKey.copy(epoch = 3L))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            NostrGroupEpochKeyBundleCodec.encode(invalid)
        }
    }
}
