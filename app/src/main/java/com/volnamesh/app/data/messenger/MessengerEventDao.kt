package com.volnamesh.app.data.messenger

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MessengerEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertHistory(message: MessengerHistoryEntity): Long

    @Query("SELECT * FROM msg_history ORDER BY createdAtSeconds ASC")
    fun observeHistory(): Flow<List<MessengerHistoryEntity>>

    @Query("DELETE FROM msg_history WHERE createdAtSeconds < :cutoffEpochSeconds")
    suspend fun deleteHistoryOlderThan(cutoffEpochSeconds: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOutbox(event: MessengerOutboxEntity): Long

    @Query("SELECT * FROM msg_outbox WHERE status = 'PENDING' AND nextAttemptAtMillis <= :nowMillis ORDER BY createdAtMillis ASC LIMIT 50")
    suspend fun pendingOutbox(nowMillis: Long): List<MessengerOutboxEntity>

    @Query("SELECT status, COUNT(*) AS count FROM msg_outbox GROUP BY status")
    fun observeOutboxStatusCounts(): Flow<List<MessengerOutboxStatusCount>>

    @Query("UPDATE msg_outbox SET attemptCount = attemptCount + 1, nextAttemptAtMillis = :nextAttemptAtMillis, lastError = :lastError WHERE eventId = :eventId AND status = 'PENDING'")
    suspend fun recordOutboxAttempt(eventId: String, nextAttemptAtMillis: Long, lastError: String?)

    @Query("UPDATE msg_outbox SET status = 'ACCEPTED', acceptedAtMillis = :acceptedAtMillis, lastError = NULL WHERE eventId = :eventId")
    suspend fun markOutboxAccepted(eventId: String, acceptedAtMillis: Long)

    @Query("SELECT * FROM msg_outbox WHERE eventId = :eventId LIMIT 1")
    suspend fun findOutbox(eventId: String): MessengerOutboxEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: MessengerEventEntity): Long

    @Query("SELECT * FROM msg_events ORDER BY createdAtSeconds ASC")
    fun observeEvents(): Flow<List<MessengerEventEntity>>

    @Query("SELECT * FROM msg_events WHERE pubkey = :pubkey ORDER BY createdAtSeconds ASC")
    fun observeEventsFrom(pubkey: String): Flow<List<MessengerEventEntity>>

    @Query("SELECT * FROM msg_events WHERE eventId = :eventId LIMIT 1")
    suspend fun findById(eventId: String): MessengerEventEntity?

    @Query("DELETE FROM msg_events WHERE createdAtSeconds < :cutoffEpochSeconds")
    suspend fun deleteOlderThan(cutoffEpochSeconds: Long): Int

    @Query("SELECT * FROM msg_contacts ORDER BY COALESCE(petname, pubkey) COLLATE NOCASE ASC")
    fun observeContacts(): Flow<List<MessengerContactEntity>>

    @Query("SELECT * FROM msg_contacts WHERE pubkey = :pubkey LIMIT 1")
    suspend fun findContact(pubkey: String): MessengerContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putContact(contact: MessengerContactEntity)

    @Query("DELETE FROM msg_contacts WHERE pubkey = :pubkey")
    suspend fun deleteContact(pubkey: String): Int

    @Query("SELECT * FROM msg_contact_blocks ORDER BY createdAtMillis DESC")
    fun observeBlockedContacts(): Flow<List<MessengerContactBlockEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM msg_contact_blocks WHERE pubkey = :pubkey)")
    suspend fun isContactBlocked(pubkey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putContactBlock(block: MessengerContactBlockEntity)

    @Query("DELETE FROM msg_contact_blocks WHERE pubkey = :pubkey")
    suspend fun unblockContact(pubkey: String): Int

    @Query("SELECT * FROM msg_contact_sync_state WHERE authorPubkey = :authorPubkey LIMIT 1")
    suspend fun findContactSyncState(authorPubkey: String): MessengerContactSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putContactSyncState(state: MessengerContactSyncStateEntity)

    @Query("DELETE FROM msg_contacts")
    suspend fun clearSyncedContacts()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceSyncedContacts(contacts: List<MessengerContactEntity>)

    /** Atomically applies only a newer replaceable kind-3 event. */
    @Transaction
    suspend fun replaceContactListIfNewer(
        authorPubkey: String,
        eventId: String,
        createdAtSeconds: Long,
        contacts: List<MessengerContactEntity>
    ): Boolean {
        val previous = findContactSyncState(authorPubkey)
        if (previous != null) {
            if (previous.lastCreatedAtSeconds > createdAtSeconds) return false
            if (previous.lastCreatedAtSeconds == createdAtSeconds && previous.lastEventId <= eventId) return false
        }
        clearSyncedContacts()
        if (contacts.isNotEmpty()) replaceSyncedContacts(contacts)
        putContactSyncState(
            MessengerContactSyncStateEntity(
                authorPubkey = authorPubkey,
                lastCreatedAtSeconds = createdAtSeconds,
                lastEventId = eventId
            )
        )
        return true
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupEpochKey(key: MessengerGroupEpochKeyEntity): Long

    @Query("SELECT * FROM msg_group_epoch_keys WHERE groupId = :groupId AND epoch = :epoch LIMIT 1")
    suspend fun findGroupEpochKey(groupId: String, epoch: Long): MessengerGroupEpochKeyEntity?

    @Query("SELECT * FROM msg_group_epoch_keys WHERE groupId = :groupId ORDER BY epoch DESC")
    suspend fun getGroupEpochKeys(groupId: String): List<MessengerGroupEpochKeyEntity>

    @Query("SELECT * FROM msg_group_invites WHERE status = 'PENDING' ORDER BY createdAtSeconds DESC")
    fun observePendingGroupInvites(): Flow<List<MessengerGroupInviteEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupInvite(invite: MessengerGroupInviteEntity): Long

    @Query("SELECT * FROM msg_group_invites WHERE inviteId = :inviteId LIMIT 1")
    suspend fun findGroupInvite(inviteId: String): MessengerGroupInviteEntity?

    @Query("UPDATE msg_group_invites SET status = :status WHERE inviteId = :inviteId AND status = 'PENDING'")
    suspend fun updateGroupInviteStatus(inviteId: String, status: String): Int

    @Query("UPDATE msg_group_invites SET status = :status WHERE inviteId = :inviteId AND status = 'SENT'")
    suspend fun updateSentGroupInviteStatus(inviteId: String, status: String): Int

    /** Accepts a pending invite and creates its local group roster atomically. */
    @Transaction
    suspend fun acceptGroupInvite(
        inviteId: String,
        group: MessengerGroupEntity,
        members: List<MessengerGroupMemberEntity>
    ): Boolean {
        val invite = findGroupInvite(inviteId) ?: return false
        if (invite.status != INVITE_PENDING) return false
        if (invite.creatorPubkey != group.creatorPubkey || invite.title != group.title) return false
        if (members.none { it.pubkey == invite.inviteePubkey && it.role == MEMBER_ROLE }) return false
        createGroupWithMembers(group, members)
        return updateGroupInviteStatus(inviteId, INVITE_ACCEPTED) == 1
    }

    /** Applies a verified response only to the exact invitation sent by this creator. */
    @Transaction
    suspend fun applyGroupInviteResponse(
        inviteId: String,
        groupId: String,
        authenticatedInviteePubkey: String,
        localCreatorPubkey: String,
        accepted: Boolean,
        nowMillis: Long
    ): Boolean {
        val invite = findGroupInvite(inviteId) ?: return false
        if (invite.status != INVITE_SENT) return false
        if (invite.groupId != groupId || invite.inviteePubkey != authenticatedInviteePubkey) return false
        if (invite.creatorPubkey != localCreatorPubkey) return false
        val group = findGroup(groupId) ?: return false
        if (group.creatorPubkey != localCreatorPubkey) return false
        if (accepted) {
            val inserted = addGroupMemberIfAbsent(
                MessengerGroupMemberEntity(groupId, authenticatedInviteePubkey, MEMBER_ROLE, nowMillis),
                MAX_GROUP_MEMBERS
            )
            if (!inserted) {
                val existing = getGroupMembers(groupId).any { it.pubkey == authenticatedInviteePubkey && it.role == MEMBER_ROLE }
                if (!existing) return false
            }
            updateGroup(group.copy(updatedAtMillis = nowMillis, membershipRevision = group.membershipRevision + 1L))
        }
        return updateSentGroupInviteStatus(inviteId, if (accepted) INVITE_ACCEPTED else INVITE_REJECTED) == 1
    }
    /** Applies only a newer creator-authenticated roster snapshot in one transaction. */
    @Transaction
    suspend fun applyGroupRosterSnapshot(
        groupId: String,
        title: String,
        creatorPubkey: String,
        revision: Long,
        members: List<MessengerGroupMemberEntity>,
        localPubkey: String,
        nowMillis: Long
    ): Boolean {
        val group = findGroup(groupId) ?: return false
        if (!group.localMembershipActive) return false
        if (group.creatorPubkey != creatorPubkey || group.title != title) return false
        if (revision <= group.membershipRevision) return false
        if (members.size !in 1..MAX_GROUP_MEMBERS) return false
        if (members.none { it.pubkey == localPubkey }) return false
        if (members.any { it.groupId != groupId || !it.pubkey.matches(HEX_32) }) return false
        if (members.map { it.pubkey }.distinct().size != members.size) return false
        if (members.count { it.pubkey == creatorPubkey && it.role == OWNER_ROLE } != 1) return false
        if (members.count { it.role == OWNER_ROLE } != 1) return false
        if (members.any { it.role != OWNER_ROLE && it.role != MEMBER_ROLE }) return false
        clearGroupMembers(groupId)
        insertGroupMembers(members)
        updateGroup(group.copy(updatedAtMillis = nowMillis, membershipRevision = revision))
        return true
    }

    /** A revocation is accepted only from the known creator, for this local identity, at a newer revision. */
    @Transaction
    suspend fun applyGroupMembershipRevocation(
        groupId: String,
        creatorPubkey: String,
        targetPubkey: String,
        revision: Long,
        localPubkey: String,
        nowMillis: Long
    ): Boolean {
        val group = findGroup(groupId) ?: return false
        if (group.creatorPubkey != creatorPubkey || targetPubkey != localPubkey) return false
        if (revision <= group.membershipRevision || !group.localMembershipActive) return false
        updateGroup(group.copy(updatedAtMillis = nowMillis, membershipRevision = revision, localMembershipActive = false))
        removeGroupMember(groupId, localPubkey)
        return true
    }

    @Query("SELECT * FROM msg_group_messages WHERE groupId = :groupId ORDER BY createdAtSeconds ASC")
    fun observeGroupMessages(groupId: String): Flow<List<MessengerGroupMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupMessage(message: MessengerGroupMessageEntity): Long

    /** Stores a message only if its authenticated sender is still a member at this exact roster revision. */
    @Transaction
    suspend fun insertIncomingGroupMessageIfCurrent(
        message: MessengerGroupMessageEntity,
        membershipRevision: Long
    ): Boolean {
        val group = findGroup(message.groupId) ?: return false
        if (!group.localMembershipActive || membershipRevision != group.membershipRevision) return false
        if (getGroupMembers(message.groupId).none { it.pubkey == message.senderPubkey }) return false
        return insertGroupMessage(message) != -1L
    }

    @Query("SELECT * FROM msg_groups ORDER BY updatedAtMillis DESC")
    fun observeGroups(): Flow<List<MessengerGroupEntity>>

    @Query("SELECT * FROM msg_groups WHERE groupId = :groupId LIMIT 1")
    suspend fun findGroup(groupId: String): MessengerGroupEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGroup(group: MessengerGroupEntity)

    @Update
    suspend fun updateGroup(group: MessengerGroupEntity)

    @Query("DELETE FROM msg_groups WHERE groupId = :groupId")
    suspend fun deleteGroup(groupId: String): Int

    @Query("SELECT * FROM msg_group_members WHERE groupId = :groupId ORDER BY addedAtMillis ASC")
    fun observeGroupMembers(groupId: String): Flow<List<MessengerGroupMemberEntity>>

    @Query("SELECT * FROM msg_group_members WHERE groupId = :groupId ORDER BY addedAtMillis ASC")
    suspend fun getGroupMembers(groupId: String): List<MessengerGroupMemberEntity>

    @Query("DELETE FROM msg_group_members WHERE groupId = :groupId AND pubkey = :pubkey")
    suspend fun removeGroupMember(groupId: String, pubkey: String): Int

    /** Removes only a non-owner member; the creator remains the permanent local owner. */
    @Transaction
    suspend fun removeGroupMemberIfNotOwner(groupId: String, pubkey: String): Boolean {
        val group = findGroup(groupId) ?: return false
        if (group.creatorPubkey == pubkey) return false
        val member = getGroupMembers(groupId).firstOrNull { it.pubkey == pubkey } ?: return false
        if (member.role != MEMBER_ROLE) return false
        return removeGroupMember(groupId, pubkey) > 0
    }

    /** Removes a member and advances the roster revision atomically on the creator device. */
    @Transaction
    suspend fun removeGroupMemberAndAdvanceRevision(
        groupId: String,
        pubkey: String,
        localCreatorPubkey: String,
        nowMillis: Long
    ): Long? {
        val group = findGroup(groupId) ?: return null
        if (group.creatorPubkey != localCreatorPubkey || !group.localMembershipActive) return null
        if (pubkey == localCreatorPubkey) return null
        val member = getGroupMembers(groupId).firstOrNull { it.pubkey == pubkey } ?: return null
        if (member.role != MEMBER_ROLE) return null
        if (removeGroupMember(groupId, pubkey) != 1) return null
        val revision = group.membershipRevision + 1L
        updateGroup(group.copy(updatedAtMillis = nowMillis, membershipRevision = revision))
        return revision
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupMembers(members: List<MessengerGroupMemberEntity>)

    /** Adds one member atomically, rejecting duplicates and groups at capacity. */
    @Transaction
    suspend fun addGroupMemberIfAbsent(
        member: MessengerGroupMemberEntity,
        maxMembers: Int
    ): Boolean {
        require(maxMembers in 1..MAX_GROUP_MEMBERS) { "Invalid group member limit" }
        if (!member.pubkey.matches(HEX_32) || member.role != MEMBER_ROLE) return false
        if (findGroup(member.groupId) == null) return false
        val current = getGroupMembers(member.groupId)
        if (current.any { it.pubkey == member.pubkey } || current.size >= maxMembers) return false
        insertGroupMembers(listOf(member))
        return getGroupMembers(member.groupId).any { it.pubkey == member.pubkey }
    }

    @Query("DELETE FROM msg_group_members WHERE groupId = :groupId")
    suspend fun clearGroupMembers(groupId: String)

    /** Creates the group and its initial roster atomically in the local database. */
    @Transaction
    suspend fun createGroupWithMembers(
        group: MessengerGroupEntity,
        members: List<MessengerGroupMemberEntity>
    ) {
        require(group.groupId.matches(HEX_32) && group.creatorPubkey.matches(HEX_32)) {
            "Group ID and creator must be 32-byte hexadecimal values"
        }
        require(group.title.isNotBlank() && group.title.length <= 48) {
            "Group title must contain 1 to 48 characters"
        }
        require(members.size in 1..MAX_GROUP_MEMBERS) {
            "Initial group roster must contain between 1 and $MAX_GROUP_MEMBERS members"
        }
        require(members.all { it.groupId == group.groupId && it.pubkey.matches(HEX_32) }) {
            "Every member must have a valid public key and belong to the group being created"
        }
        require(members.map { it.pubkey }.distinct().size == members.size) {
            "Group roster must not contain duplicate public keys"
        }
        require(members.count { it.role == OWNER_ROLE && it.pubkey == group.creatorPubkey } == 1) {
            "The group creator must appear exactly once as OWNER"
        }
        require(members.all { it.role == OWNER_ROLE || it.role == MEMBER_ROLE }) {
            "Group roster contains an unsupported role"
        }
        require(members.count { it.role == OWNER_ROLE } == 1) {
            "A local group must have exactly one OWNER"
        }
        insertGroup(group)
        if (members.isNotEmpty()) insertGroupMembers(members)
    }

    /** Replaces a roster atomically after the caller has validated membership changes. */
    @Transaction
    suspend fun replaceGroupRoster(groupId: String, members: List<MessengerGroupMemberEntity>) {
        val group = findGroup(groupId) ?: error("Group does not exist")
        require(members.all { it.groupId == groupId && it.pubkey.matches(HEX_32) }) {
            "Every member must have a valid public key and belong to the target group"
        }
        require(members.size in 1..MAX_GROUP_MEMBERS) {
            "Group roster must contain between 1 and $MAX_GROUP_MEMBERS members"
        }
        require(members.map { it.pubkey }.distinct().size == members.size) {
            "Group roster must not contain duplicate public keys"
        }
        require(members.count { it.role == OWNER_ROLE && it.pubkey == group.creatorPubkey } == 1) {
            "The original group creator must remain the sole OWNER"
        }
        require(members.count { it.role == OWNER_ROLE } == 1) {
            "Group roster must contain exactly one OWNER"
        }
        require(members.all { it.role == OWNER_ROLE || it.role == MEMBER_ROLE }) {
            "Group roster contains an unsupported role"
        }
        clearGroupMembers(groupId)
        insertGroupMembers(members)
    }

    companion object {
        const val MAX_GROUP_MEMBERS = 100
        const val OWNER_ROLE = "OWNER"
        const val MEMBER_ROLE = "MEMBER"
        const val INVITE_PENDING = "PENDING"
        const val INVITE_SENT = "SENT"
        const val INVITE_ACCEPTED = "ACCEPTED"
        const val INVITE_REJECTED = "REJECTED"
        val HEX_32 = Regex("[0-9a-fA-F]{64}")
    }
}
