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
