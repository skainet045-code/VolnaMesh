package com.volnamesh.app.data.chat

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatMessageDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: ChatMessageEntity): Long

    @Query("SELECT * FROM chat_messages WHERE channelId = :channelId AND recipientId = '*' AND payloadType = 1 ORDER BY timestampEpochMillis ASC")
    fun observeChannel(channelId: Int): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId AND payloadType = 1 ORDER BY timestampEpochMillis ASC")
    fun observeConversation(conversationId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT DISTINCT conversationId FROM chat_messages WHERE conversationId != '' AND conversationId NOT LIKE 'voice-note:%' ORDER BY conversationId")
    fun observeConversationIds(): Flow<List<String>>

    @Query("SELECT DISTINCT conversationId FROM chat_messages WHERE channelId = :channelId AND payloadType = 7 ORDER BY conversationId")
    fun observeVoiceNoteSessionKeys(channelId: Int): Flow<List<String>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :sessionKey AND payloadType = 7 ORDER BY timestampEpochMillis ASC")
    suspend fun getVoiceNotePackets(sessionKey: String): List<ChatMessageEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM chat_messages WHERE conversationId = :sessionKey AND payloadType = 7 AND routeLabel = 'voice-note-aborted')")
    suspend fun hasVoiceNoteAbortTombstone(sessionKey: String): Boolean

    @Query("DELETE FROM chat_messages WHERE conversationId = :sessionKey AND payloadType = 7")
    suspend fun deleteVoiceNotePackets(sessionKey: String): Int

    @Transaction
    suspend fun replaceVoiceNoteArchiveWithAbortTombstone(
        sessionKey: String,
        tombstone: ChatMessageEntity
    ) {
        deleteVoiceNotePackets(sessionKey)
        insert(tombstone)
    }

    @Query("DELETE FROM chat_messages WHERE timestampEpochMillis < :olderThan")
    suspend fun deleteOlderThan(olderThan: Long): Int
}
