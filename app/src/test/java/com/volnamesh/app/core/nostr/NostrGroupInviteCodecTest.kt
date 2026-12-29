package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NostrGroupInviteCodecTest {
    private val creator = "1".repeat(64)
    private val invitee = "2".repeat(64)
    private val invite = NostrGroupInvite(
        groupId = "3".repeat(64),
        title = "Команда",
        creatorPubkey = creator,
        inviteePubkey = invitee,
        createdAtSeconds = 1_800_000_000L
    )

    @Test
    fun roundTripsInvitationAndBindsSenderAndRecipient() {
        val encoded = NostrGroupInviteCodec.encode(invite)
        val decoded = NostrGroupInviteCodec.decode(encoded, creator, invitee)

        assertEquals(invite, decoded)
    }

    @Test
    fun rejectsInvitationFromDifferentAuthenticatedSender() {
        val encoded = NostrGroupInviteCodec.encode(invite)
        assertNull(NostrGroupInviteCodec.decode(encoded, "4".repeat(64), invitee))
    }

    @Test
    fun rejectsInvitationAddressedToDifferentIdentity() {
        val encoded = NostrGroupInviteCodec.encode(invite)
        assertNull(NostrGroupInviteCodec.decode(encoded, creator, "5".repeat(64)))
    }

    @Test
    fun rejectsUnsupportedProtocolVersion() {
        val encoded = NostrGroupInviteCodec.encode(invite).replace("\"version\":1", "\"version\":2")
        assertNull(NostrGroupInviteCodec.decode(encoded, creator, invitee))
    }

    @Test
    fun rejectsMalformedGroupAndSelfInvitation() {
        val malformedGroup = invite.copy(groupId = "not-a-group-id")
        try {
            NostrGroupInviteCodec.encode(malformedGroup)
            throw AssertionError("Malformed group ID must be rejected")
        } catch (_: IllegalArgumentException) {
        }

        val selfInvite = invite.copy(inviteePubkey = creator)
        try {
            NostrGroupInviteCodec.encode(selfInvite)
            throw AssertionError("Self invitation must be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun rejectsNonInvitationContent() {
        assertNull(NostrGroupInviteCodec.decode("plain text", creator, invitee))
    }

    @Test
    fun invitationResponseBindsInviteIdGroupSenderAndRecipient() {
        val response = NostrGroupInviteResponse(
            inviteId = invite.inviteId,
            groupId = invite.groupId,
            creatorPubkey = creator,
            inviteePubkey = invitee,
            accepted = true,
            respondedAtSeconds = 1_800_000_100L
        )
        val encoded = NostrGroupInviteResponseCodec.encode(response)
        assertEquals(response, NostrGroupInviteResponseCodec.decode(encoded, invitee, creator))
        assertNull(NostrGroupInviteResponseCodec.decode(encoded, creator, invitee))
        assertNull(NostrGroupInviteResponseCodec.decode(encoded, invitee, "5".repeat(64)))
    }

    @Test
    fun invitationResponseRejectsWrongProtocolVersionAndMalformedInviteId() {
        val response = NostrGroupInviteResponse(
            inviteId = invite.inviteId,
            groupId = invite.groupId,
            creatorPubkey = creator,
            inviteePubkey = invitee,
            accepted = false,
            respondedAtSeconds = 1_800_000_100L
        )
        val encoded = NostrGroupInviteResponseCodec.encode(response)
        assertNull(NostrGroupInviteResponseCodec.decode(encoded.replace("\"version\":1", "\"version\":2"), invitee, creator))
        assertNull(NostrGroupInviteResponseCodec.decode(encoded.replace(invite.inviteId, "bad-id"), invitee, creator))
    }

    @Test
    fun rosterSnapshotBindsCreatorRecipientAndMembershipRevision() {
        val snapshot = NostrGroupRosterSnapshot(
            groupId = "6".repeat(64),
            title = "Команда",
            creatorPubkey = creator,
            revision = 2L,
            members = listOf(
                NostrGroupRosterMember(creator, "OWNER"),
                NostrGroupRosterMember(invitee, "MEMBER")
            )
        )
        val encoded = NostrGroupRosterCodec.encode(snapshot)
        assertEquals(snapshot, NostrGroupRosterCodec.decode(encoded, creator, invitee))
        assertNull(NostrGroupRosterCodec.decode(encoded, invitee, creator))
        assertNull(NostrGroupRosterCodec.decode(encoded, creator, "7".repeat(64)))
    }

    @Test
    fun rosterSnapshotRejectsDuplicateMembersAndMissingCreatorOwner() {
        val duplicate = NostrGroupRosterSnapshot(
            groupId = "8".repeat(64),
            title = "Duplicate",
            creatorPubkey = creator,
            revision = 1L,
            members = listOf(
                NostrGroupRosterMember(creator, "OWNER"),
                NostrGroupRosterMember(invitee, "MEMBER"),
                NostrGroupRosterMember(invitee, "MEMBER")
            )
        )
        try {
            NostrGroupRosterCodec.encode(duplicate)
            throw AssertionError("Duplicate roster entries must be rejected")
        } catch (_: IllegalArgumentException) {
        }
        val wrongOwner = duplicate.copy(
            members = listOf(
                NostrGroupRosterMember(creator, "MEMBER"),
                NostrGroupRosterMember(invitee, "OWNER")
            )
        )
        try {
            NostrGroupRosterCodec.encode(wrongOwner)
            throw AssertionError("Roster cannot transfer ownership")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun groupTextMessageBindsAuthenticatedSenderAndRoundTrips() {
        val message = NostrGroupTextMessage(
            messageId = "123e4567-e89b-12d3-a456-426614174000",
            groupId = invite.groupId,
            senderPubkey = creator,
            membershipRevision = 3L,
            createdAtSeconds = 1_800_000_200L,
            text = "Привет, группа!"
        )
        val encoded = NostrGroupTextMessageCodec.encode(message)
        assertEquals(message, NostrGroupTextMessageCodec.decode(encoded, creator))
        assertNull(NostrGroupTextMessageCodec.decode(encoded, invitee))
    }

    @Test
    fun groupTextMessageRejectsUnknownProtocolAndOversizedPayload() {
        val message = NostrGroupTextMessage(
            messageId = "123e4567-e89b-12d3-a456-426614174000",
            groupId = invite.groupId,
            senderPubkey = creator,
            membershipRevision = 1L,
            createdAtSeconds = 1_800_000_200L,
            text = "hello"
        )
        val encoded = NostrGroupTextMessageCodec.encode(message)
        assertNull(NostrGroupTextMessageCodec.decode(encoded.replace("\"version\":1", "\"version\":9"), creator))
        try {
            NostrGroupTextMessageCodec.encode(message.copy(text = "x".repeat(16_385)))
            throw AssertionError("Oversized group text must be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }


    @Test
    fun membershipRevocationBindsCreatorTargetAndRevision() {
        val revocation = NostrGroupMembershipRevocation(
            groupId = invite.groupId,
            creatorPubkey = creator,
            targetPubkey = invitee,
            membershipRevision = 2L,
            revokedAtSeconds = 1_800_000_300L
        )
        val encoded = NostrGroupMembershipRevocationCodec.encode(revocation)
        assertEquals(revocation, NostrGroupMembershipRevocationCodec.decode(encoded, creator, invitee))
        assertNull(NostrGroupMembershipRevocationCodec.decode(encoded, "4".repeat(64), invitee))
        assertNull(NostrGroupMembershipRevocationCodec.decode(encoded, creator, creator))
        assertNull(NostrGroupMembershipRevocationCodec.decode(encoded.replace("\"version\":1", "\"version\":2"), creator, invitee))
    }

}
