package com.volnamesh.app.data.messenger

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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
}
