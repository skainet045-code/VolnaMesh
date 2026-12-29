package com.volnamesh.app.data.messenger

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessengerEventDaoTest {
    private lateinit var database: MessengerDatabase
    private lateinit var dao: MessengerEventDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            MessengerDatabase::class.java
        ).allowMainThreadQueries().build()
        dao = database.messengerEventDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun ownerCannotBeRemovedButRegularMemberCan() = runBlocking {
        val groupId = "9".repeat(64)
        val owner = "8".repeat(64)
        val member = "7".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Owner guard", owner, 1L, 1L),
            listOf(
                MessengerGroupMemberEntity(groupId, owner, "OWNER", 1L),
                MessengerGroupMemberEntity(groupId, member, "MEMBER", 1L)
            )
        )

        assertTrue(!dao.removeGroupMemberIfNotOwner(groupId, owner))
        assertTrue(dao.removeGroupMemberIfNotOwner(groupId, member))
        assertEquals(listOf(owner), dao.getGroupMembers(groupId).map { it.pubkey })
    }

    @Test
    fun rosterReplacementCannotTransferOwnershipAwayFromOriginalCreator() = runBlocking {
        val groupId = "6".repeat(64)
        val owner = "5".repeat(64)
        val member = "4".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Ownership", owner, 1L, 1L),
            listOf(
                MessengerGroupMemberEntity(groupId, owner, "OWNER", 1L),
                MessengerGroupMemberEntity(groupId, member, "MEMBER", 1L)
            )
        )

        try {
            dao.replaceGroupRoster(
                groupId,
                listOf(
                    MessengerGroupMemberEntity(groupId, owner, "MEMBER", 2L),
                    MessengerGroupMemberEntity(groupId, member, "OWNER", 2L)
                )
            )
            throw AssertionError("Roster replacement must not transfer ownership")
        } catch (expected: IllegalArgumentException) {
            assertEquals("OWNER", dao.getGroupMembers(groupId).single { it.pubkey == owner }.role)
            assertEquals("MEMBER", dao.getGroupMembers(groupId).single { it.pubkey == member }.role)
        }
    }

    @Test
    fun groupCreationRejectsRosterWithoutCreatorOwnerAndRollsBack() = runBlocking {
        val groupId = "e".repeat(64)
        val creator = "f".repeat(64)
        try {
            dao.createGroupWithMembers(
                MessengerGroupEntity(groupId, "Invalid group", creator, 1L, 1L),
                listOf(MessengerGroupMemberEntity(groupId, creator, "MEMBER", 1L))
            )
            throw AssertionError("Group creation should reject a roster without its OWNER")
        } catch (expected: IllegalArgumentException) {
            assertEquals(null, dao.findGroup(groupId))
            assertTrue(dao.getGroupMembers(groupId).isEmpty())
        }
    }

    @Test
    fun groupCreationRejectsMalformedMemberPublicKey() = runBlocking {
        val groupId = "1".repeat(64)
        val creator = "2".repeat(64)
        try {
            dao.createGroupWithMembers(
                MessengerGroupEntity(groupId, "Invalid key", creator, 1L, 1L),
                listOf(
                    MessengerGroupMemberEntity(groupId, creator, "OWNER", 1L),
                    MessengerGroupMemberEntity(groupId, "not-a-key", "MEMBER", 1L)
                )
            )
            throw AssertionError("Group creation should reject malformed member keys")
        } catch (expected: IllegalArgumentException) {
            assertEquals(null, dao.findGroup(groupId))
        }
    }

    @Test
    fun groupMemberInsertionIsAtomicAndRespectsDuplicateAndCapacityRules() = runBlocking {
        val groupId = "a".repeat(64)
        val owner = "b".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Test group", owner, 1L, 1L),
            listOf(MessengerGroupMemberEntity(groupId, owner, "OWNER", 1L))
        )

        val member = MessengerGroupMemberEntity(groupId, "c".repeat(64), "MEMBER", 2L)
        assertTrue(dao.addGroupMemberIfAbsent(member, maxMembers = 2))
        assertTrue(!dao.addGroupMemberIfAbsent(member, maxMembers = 2))
        assertTrue(
            !dao.addGroupMemberIfAbsent(
                MessengerGroupMemberEntity(groupId, "d".repeat(64), "MEMBER", 3L),
                maxMembers = 2
            )
        )
        assertEquals(2, dao.getGroupMembers(groupId).size)
    }

    @Test
    fun duplicateRelayDeliveryIsIgnoredAndDoesNotReplaceCachedEnvelope() = runBlocking {
        val eventId = "a".repeat(64)
        val original = MessengerEventEntity(
            eventId = eventId,
            pubkey = "b".repeat(64),
            createdAtSeconds = 1_700_000_000L,
            kind = 1059,
            encryptedContent = "original-ciphertext",
            tagsJson = """[["p","cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"]]""",
            relayUrl = "wss://relay-one.example"
        )
        val duplicate = original.copy(
            encryptedContent = "different-ciphertext",
            relayUrl = "wss://relay-two.example"
        )

        assertTrue(dao.insert(original) > 0L)
        assertEquals(-1L, dao.insert(duplicate))

        val cached = dao.findById(eventId)
        assertEquals("original-ciphertext", cached?.encryptedContent)
        assertEquals("wss://relay-one.example", cached?.relayUrl)
    }

    @Test
    fun acceptingPendingGroupInviteCreatesRosterAndMarksInviteAcceptedAtomically() = runBlocking {
        val groupId = "3".repeat(64)
        val creator = "4".repeat(64)
        val invitee = "5".repeat(64)
        dao.insertGroupInvite(
            MessengerGroupInviteEntity(
                "invite-" + groupId, groupId, "Invited group", creator, invitee, 1_700_000_000L,
                MessengerEventDao.INVITE_PENDING
            )
        )

        val accepted = dao.acceptGroupInvite(
            "invite-" + groupId,
            MessengerGroupEntity(groupId, "Invited group", creator, 1_700_000_000_000L, 2_000L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 2_000L),
                MessengerGroupMemberEntity(groupId, invitee, MessengerEventDao.MEMBER_ROLE, 2_000L)
            )
        )

        assertTrue(accepted)
        assertEquals(MessengerEventDao.INVITE_ACCEPTED, dao.findGroupInvite("invite-" + groupId)?.status)
        assertEquals(
            setOf(creator, invitee),
            dao.getGroupMembers(groupId).map { it.pubkey }.toSet()
        )
    }

    @Test
    fun rejectedGroupInviteDoesNotCreateMembership() = runBlocking {
        val groupId = "6".repeat(64)
        dao.insertGroupInvite(
            MessengerGroupInviteEntity(
                "invite-" + groupId, groupId, "Rejected group", "7".repeat(64), "8".repeat(64), 1_700_000_000L,
                MessengerEventDao.INVITE_PENDING
            )
        )

        assertEquals(1, dao.updateGroupInviteStatus("invite-" + groupId, MessengerEventDao.INVITE_REJECTED))
        assertEquals(MessengerEventDao.INVITE_REJECTED, dao.findGroupInvite("invite-" + groupId)?.status)
        assertEquals(null, dao.findGroup(groupId))
        assertTrue(dao.getGroupMembers(groupId).isEmpty())
        assertEquals(0, dao.updateGroupInviteStatus("invite-" + groupId, MessengerEventDao.INVITE_ACCEPTED))
    }

    @Test
    fun failedGroupInviteAcceptanceRollsBackGroupAndKeepsInvitePending() = runBlocking {
        val groupId = "9".repeat(64)
        val creator = "a".repeat(64)
        val invitee = "b".repeat(64)
        dao.insertGroupInvite(
            MessengerGroupInviteEntity(
                "invite-" + groupId, groupId, "Atomic invite", creator, invitee, 1_700_000_000L,
                MessengerEventDao.INVITE_PENDING
            )
        )

        val accepted = dao.acceptGroupInvite(
            "invite-" + groupId,
            MessengerGroupEntity(groupId, "Atomic invite", creator, 1_700_000_000_000L, 2_000L),
            listOf(MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 2_000L))
        )
        assertTrue(!accepted)
        assertEquals(null, dao.findGroup(groupId))
        assertEquals(MessengerEventDao.INVITE_PENDING, dao.findGroupInvite("invite-" + groupId)?.status)
        assertTrue(dao.getGroupMembers(groupId).isEmpty())
    }


    @Test
    fun multipleInvitationsForSameGroupAreTrackedIndependently() = runBlocking {
        val groupId = "c".repeat(64)
        val creator = "d".repeat(64)
        val firstInvitee = "e".repeat(64)
        val secondInvitee = "f".repeat(64)
        dao.insertGroupInvite(
            MessengerGroupInviteEntity("invite-one", groupId, "Shared group", creator, firstInvitee, 10L, MessengerEventDao.INVITE_PENDING)
        )
        dao.insertGroupInvite(
            MessengerGroupInviteEntity("invite-two", groupId, "Shared group", creator, secondInvitee, 11L, MessengerEventDao.INVITE_PENDING)
        )

        assertEquals(1, dao.updateGroupInviteStatus("invite-one", MessengerEventDao.INVITE_REJECTED))
        assertEquals(MessengerEventDao.INVITE_REJECTED, dao.findGroupInvite("invite-one")?.status)
        assertEquals(MessengerEventDao.INVITE_PENDING, dao.findGroupInvite("invite-two")?.status)
    }


    @Test
    fun authenticatedAcceptanceAddsMemberAndClosesExactSentInvitation() = runBlocking {
        val groupId = "1".repeat(64)
        val creator = "2".repeat(64)
        val invitee = "3".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Receipts", creator, 1L, 1L),
            listOf(MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 1L))
        )
        dao.insertGroupInvite(
            MessengerGroupInviteEntity("receipt-invite", groupId, "Receipts", creator, invitee, 10L, MessengerEventDao.INVITE_SENT)
        )

        val applied = dao.applyGroupInviteResponse(
            inviteId = "receipt-invite",
            groupId = groupId,
            authenticatedInviteePubkey = invitee,
            localCreatorPubkey = creator,
            accepted = true,
            nowMillis = 20L
        )

        assertTrue(applied)
        assertEquals(MessengerEventDao.INVITE_ACCEPTED, dao.findGroupInvite("receipt-invite")?.status)
        assertEquals(2L, dao.findGroup(groupId)?.membershipRevision)
        assertTrue(dao.getGroupMembers(groupId).any { it.pubkey == invitee && it.role == MessengerEventDao.MEMBER_ROLE })
        assertTrue(!dao.applyGroupInviteResponse("receipt-invite", groupId, invitee, creator, true, 21L))
        assertEquals(2L, dao.findGroup(groupId)?.membershipRevision)
    }

    @Test
    fun forgedOrMismatchedInvitationResponseCannotChangeRosterOrStatus() = runBlocking {
        val groupId = "4".repeat(64)
        val creator = "5".repeat(64)
        val invitee = "6".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Protected", creator, 1L, 1L),
            listOf(MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 1L))
        )
        dao.insertGroupInvite(
            MessengerGroupInviteEntity("protected-invite", groupId, "Protected", creator, invitee, 10L, MessengerEventDao.INVITE_SENT)
        )

        assertTrue(!dao.applyGroupInviteResponse("protected-invite", groupId, "7".repeat(64), creator, true, 20L))
        assertTrue(!dao.applyGroupInviteResponse("protected-invite", groupId, invitee, "8".repeat(64), true, 20L))
        assertEquals(MessengerEventDao.INVITE_SENT, dao.findGroupInvite("protected-invite")?.status)
        assertEquals(1, dao.getGroupMembers(groupId).size)
    }

    @Test
    fun newerCreatorRosterSnapshotSynchronizesMembersAndRejectsReplay() = runBlocking {
        val groupId = "9".repeat(64)
        val creator = "8".repeat(64)
        val firstMember = "7".repeat(64)
        val newMember = "6".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Roster sync", creator, 1L, 1L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 1L),
                MessengerGroupMemberEntity(groupId, firstMember, MessengerEventDao.MEMBER_ROLE, 1L)
            )
        )

        val applied = dao.applyGroupRosterSnapshot(
            groupId = groupId,
            title = "Roster sync",
            creatorPubkey = creator,
            revision = 2L,
            members = listOf(
                MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 2L),
                MessengerGroupMemberEntity(groupId, firstMember, MessengerEventDao.MEMBER_ROLE, 2L),
                MessengerGroupMemberEntity(groupId, newMember, MessengerEventDao.MEMBER_ROLE, 2L)
            ),
            localPubkey = firstMember,
            nowMillis = 2L
        )

        assertTrue(applied)
        assertEquals(2L, dao.findGroup(groupId)?.membershipRevision)
        assertEquals(setOf(creator, firstMember, newMember), dao.getGroupMembers(groupId).map { it.pubkey }.toSet())
        assertTrue(
            !dao.applyGroupRosterSnapshot(
                groupId, "Roster sync", creator, 2L,
                listOf(
                    MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 3L),
                    MessengerGroupMemberEntity(groupId, firstMember, MessengerEventDao.MEMBER_ROLE, 3L)
                ),
                firstMember, 3L
            )
        )
        assertEquals(3, dao.getGroupMembers(groupId).size)
    }

    @Test
    fun rosterSnapshotCannotChangeCreatorOrRemoveLocalIdentity() = runBlocking {
        val groupId = "5".repeat(64)
        val creator = "4".repeat(64)
        val local = "3".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Roster guard", creator, 1L, 1L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 1L),
                MessengerGroupMemberEntity(groupId, local, MessengerEventDao.MEMBER_ROLE, 1L)
            )
        )

        assertTrue(
            !dao.applyGroupRosterSnapshot(
                groupId, "Roster guard", "2".repeat(64), 2L,
                listOf(MessengerGroupMemberEntity(groupId, "2".repeat(64), MessengerEventDao.OWNER_ROLE, 2L)),
                local, 2L
            )
        )
        assertTrue(
            !dao.applyGroupRosterSnapshot(
                groupId, "Roster guard", creator, 2L,
                listOf(MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 2L)),
                local, 2L
            )
        )
        assertEquals(1L, dao.findGroup(groupId)?.membershipRevision)
        assertEquals(2, dao.getGroupMembers(groupId).size)
    }

    @Test
    fun groupMessageRequiresCurrentMemberAndDeduplicatesByMessageId() = runBlocking {
        val groupId = "a".repeat(64)
        val creator = "b".repeat(64)
        val member = "c".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Messages", creator, 1L, 2L, membershipRevision = 2L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 1L),
                MessengerGroupMemberEntity(groupId, member, MessengerEventDao.MEMBER_ROLE, 2L)
            )
        )
        val message = MessengerGroupMessageEntity(
            "123e4567-e89b-12d3-a456-426614174000",
            groupId, member, 10L, false, "encrypted"
        )

        assertTrue(!dao.insertIncomingGroupMessageIfCurrent(message, 1L))
        assertTrue(dao.insertIncomingGroupMessageIfCurrent(message, 2L))
        assertTrue(!dao.insertIncomingGroupMessageIfCurrent(message, 2L))
        assertEquals(1, dao.observeGroupMessages(groupId).first().size)
    }

    @Test
    fun groupMessageRejectsNonMemberAndFutureRosterRevision() = runBlocking {
        val groupId = "d".repeat(64)
        val creator = "e".repeat(64)
        val outsider = "f".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Message guard", creator, 1L, 1L),
            listOf(MessengerGroupMemberEntity(groupId, creator, MessengerEventDao.OWNER_ROLE, 1L))
        )
        val fromOutsider = MessengerGroupMessageEntity(
            "123e4567-e89b-12d3-a456-426614174001",
            groupId, outsider, 10L, false, "encrypted"
        )
        val fromFuture = fromOutsider.copy(
            messageId = "123e4567-e89b-12d3-a456-426614174002",
            senderPubkey = creator
        )

        assertTrue(!dao.insertIncomingGroupMessageIfCurrent(fromOutsider, 1L))
        assertTrue(!dao.insertIncomingGroupMessageIfCurrent(fromFuture, 2L))
        assertEquals(0, dao.observeGroupMessages(groupId).first().size)
    }


    @Test
    fun membershipRevocationRequiresCreatorTargetAndNewerRevision() = runBlocking {
        val groupId = "a".repeat(64)
        val creator = "b".repeat(64)
        val local = "c".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Revocation", creator, 1L, 1L, membershipRevision = 3L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, "OWNER", 1L),
                MessengerGroupMemberEntity(groupId, local, "MEMBER", 1L)
            )
        )
        assertTrue(!dao.applyGroupMembershipRevocation(groupId, "d".repeat(64), local, 4L, local, 10L))
        assertTrue(!dao.applyGroupMembershipRevocation(groupId, creator, "e".repeat(64), 4L, local, 10L))
        assertTrue(!dao.applyGroupMembershipRevocation(groupId, creator, local, 3L, local, 10L))
        assertTrue(dao.applyGroupMembershipRevocation(groupId, creator, local, 4L, local, 10L))
        assertTrue(!dao.applyGroupMembershipRevocation(groupId, creator, local, 5L, local, 11L))
        val group = dao.findGroup(groupId)!!
        assertTrue(!group.localMembershipActive)
        assertEquals(4L, group.membershipRevision)
        assertTrue(dao.getGroupMembers(groupId).none { it.pubkey == local })
    }

    @Test
    fun revokedLocalMembershipRejectsIncomingGroupMessages() = runBlocking {
        val groupId = "f".repeat(64)
        val creator = "e".repeat(64)
        val local = "d".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Revoked history", creator, 1L, 1L, membershipRevision = 1L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, "OWNER", 1L),
                MessengerGroupMemberEntity(groupId, local, "MEMBER", 1L)
            )
        )
        assertTrue(dao.applyGroupMembershipRevocation(groupId, creator, local, 2L, local, 20L))
        val incoming = MessengerGroupMessageEntity(
            "123e4567-e89b-12d3-a456-426614174003", groupId, creator, 21L, false, "ciphertext"
        )
        assertTrue(!dao.insertIncomingGroupMessageIfCurrent(incoming, 1L))
        assertEquals(0, dao.observeGroupMessages(groupId).first().size)
    }


    @Test
    fun memberRemovalAndRosterRevisionAdvanceAreAtomic() = runBlocking {
        val groupId = "9".repeat(64)
        val creator = "8".repeat(64)
        val member = "7".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "Atomic remove", creator, 1L, 1L, membershipRevision = 5L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, "OWNER", 1L),
                MessengerGroupMemberEntity(groupId, member, "MEMBER", 1L)
            )
        )
        assertTrue(dao.removeGroupMemberAndAdvanceRevision(groupId, member, "6".repeat(64), 20L) == null)
        assertEquals(6L, dao.removeGroupMemberAndAdvanceRevision(groupId, member, creator, 21L))
        assertEquals(6L, dao.findGroup(groupId)!!.membershipRevision)
        assertEquals(listOf(creator), dao.getGroupMembers(groupId).map { it.pubkey })
    }


    @Test
    fun newerRosterSnapshotCannotReactivateRevokedMembership() = runBlocking {
        val groupId = "1".repeat(64)
        val creator = "2".repeat(64)
        val local = "3".repeat(64)
        dao.createGroupWithMembers(
            MessengerGroupEntity(groupId, "No silent rejoin", creator, 1L, 1L, membershipRevision = 2L),
            listOf(
                MessengerGroupMemberEntity(groupId, creator, "OWNER", 1L),
                MessengerGroupMemberEntity(groupId, local, "MEMBER", 1L)
            )
        )
        assertTrue(dao.applyGroupMembershipRevocation(groupId, creator, local, 3L, local, 10L))
        val snapshot = listOf(
            MessengerGroupMemberEntity(groupId, creator, "OWNER", 11L),
            MessengerGroupMemberEntity(groupId, local, "MEMBER", 11L)
        )

        assertTrue(!dao.applyGroupRosterSnapshot(groupId, "No silent rejoin", creator, 4L, snapshot, local, 12L))
        assertTrue(!dao.findGroup(groupId)!!.localMembershipActive)
        assertTrue(dao.getGroupMembers(groupId).none { it.pubkey == local })
    }


    @Test
    fun groupEpochKeysAreUniquePerGroupAndEpochAndFirstCiphertextWins() = runBlocking {
        val groupId = "a".repeat(64)
        val otherGroupId = "b".repeat(64)
        val first = MessengerGroupEpochKeyEntity(
            groupId, 1L, "c".repeat(64), "encrypted-key-one", 10L
        )
        val conflicting = first.copy(
            rosterHash = "d".repeat(64),
            encryptedKey = "encrypted-key-two",
            createdAtMillis = 20L
        )

        assertTrue(dao.insertGroupEpochKey(first) > 0L)
        assertEquals(-1L, dao.insertGroupEpochKey(conflicting))
        assertTrue(
            dao.insertGroupEpochKey(first.copy(groupId = otherGroupId)) > 0L
        )

        assertEquals(first, dao.findGroupEpochKey(groupId, 1L))
        assertEquals("encrypted-key-one", dao.findGroupEpochKey(groupId, 1L)?.encryptedKey)
        assertEquals(null, dao.findGroupEpochKey(groupId, 2L))
        assertEquals(1, dao.getGroupEpochKeys(otherGroupId).size)
    }

    @Test
    fun groupEpochKeysAreListedNewestFirstAndRemainScopedToTheirGroup() = runBlocking {
        val groupId = "e".repeat(64)
        val otherGroupId = "f".repeat(64)
        val hash = "1".repeat(64)
        dao.insertGroupEpochKey(MessengerGroupEpochKeyEntity(groupId, 1L, hash, "cipher-1", 10L))
        dao.insertGroupEpochKey(MessengerGroupEpochKeyEntity(groupId, 3L, hash, "cipher-3", 30L))
        dao.insertGroupEpochKey(MessengerGroupEpochKeyEntity(groupId, 2L, hash, "cipher-2", 20L))
        dao.insertGroupEpochKey(MessengerGroupEpochKeyEntity(otherGroupId, 9L, hash, "other", 40L))

        assertEquals(listOf(3L, 2L, 1L), dao.getGroupEpochKeys(groupId).map { it.epoch })
        assertEquals(listOf(9L), dao.getGroupEpochKeys(otherGroupId).map { it.epoch })
    }

}
