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

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupMembers(members: List<MessengerGroupMemberEntity>)

    @Query("DELETE FROM msg_group_members WHERE groupId = :groupId")
    suspend fun clearGroupMembers(groupId: String)

    /** Creates the group and its initial roster atomically in the local database. */
    @Transaction
    suspend fun createGroupWithMembers(
        group: MessengerGroupEntity,
        members: List<MessengerGroupMemberEntity>
    ) {
        require(members.all { it.groupId == group.groupId }) {
            "Every member must belong to the group being created"
        }
        require(members.map { it.pubkey }.distinct().size == members.size) {
            "Group roster must not contain duplicate public keys"
        }
        insertGroup(group)
        if (members.isNotEmpty()) insertGroupMembers(members)
    }

    /** Replaces a roster atomically after the caller has validated membership changes. */
    @Transaction
    suspend fun replaceGroupRoster(groupId: String, members: List<MessengerGroupMemberEntity>) {
        require(members.all { it.groupId == groupId }) {
            "Every member must belong to the target group"
        }
        require(members.map { it.pubkey }.distinct().size == members.size) {
            "Group roster must not contain duplicate public keys"
        }
        clearGroupMembers(groupId)
        if (members.isNotEmpty()) insertGroupMembers(members)
    }
}
