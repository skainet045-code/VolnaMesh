package com.volnamesh.app.data.chat

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatMessageDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: ChatMessageEntity): Long

    @Query("SELECT * FROM chat_messages WHERE channelId = :channelId AND recipientId = '*' ORDER BY timestampEpochMillis ASC")
    fun observeChannel(channelId: Int): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY timestampEpochMillis ASC")
    fun observeConversation(conversationId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT DISTINCT conversationId FROM chat_messages WHERE conversationId != '' ORDER BY conversationId")
    fun observeConversationIds(): Flow<List<String>>

    @Query("DELETE FROM chat_messages WHERE timestampEpochMillis < :olderThan")
    suspend fun deleteOlderThan(olderThan: Long): Int
}
