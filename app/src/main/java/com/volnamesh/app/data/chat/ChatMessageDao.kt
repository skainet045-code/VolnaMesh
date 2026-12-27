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

    @Query("SELECT * FROM chat_messages WHERE channelId = :channelId AND recipientId = '*' AND payloadType IN (1, 8, 11) ORDER BY timestampEpochMillis ASC")
    fun observeChannel(channelId: Int): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId AND payloadType IN (1, 8, 11) ORDER BY timestampEpochMillis ASC")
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

    @Query("SELECT * FROM chat_messages WHERE payloadType = 7 AND routeLabel = 'voice-note-pending' ORDER BY timestampEpochMillis ASC, id ASC LIMIT :limit")
    suspend fun getPendingVoiceNotePackets(limit: Int): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE payloadType IN (1, 11) AND routeLabel = 'outgoing-pending' ORDER BY timestampEpochMillis ASC, id ASC LIMIT :limit")
    suspend fun getPendingOutgoingPackets(limit: Int): List<ChatMessageEntity>

    @Query("UPDATE chat_messages SET routeLabel = CASE WHEN payloadType = 11 THEN 'Фото отправлено в Mesh' ELSE 'Отправлено в Mesh' END WHERE packetId = :packetId AND routeLabel = 'outgoing-pending'")
    suspend fun markOutgoingPacketAccepted(packetId: String): Int

    @Query("UPDATE chat_messages SET routeLabel = 'Не удалось восстановить отправку' WHERE packetId = :packetId AND routeLabel = 'outgoing-pending'")
    suspend fun markOutgoingPacketCorrupt(packetId: String): Int

    @Query("UPDATE chat_messages SET routeLabel = 'voice-note' WHERE packetId = :packetId AND routeLabel = 'voice-note-pending'")
    suspend fun markVoiceNotePacketAccepted(packetId: String): Int

    @Query("UPDATE chat_messages SET routeLabel = 'voice-note-corrupt' WHERE packetId = :packetId AND routeLabel = 'voice-note-pending'")
    suspend fun markVoiceNotePacketCorrupt(packetId: String): Int

    @Transaction
    suspend fun replaceVoiceNoteArchiveWithAbortTombstone(
        sessionKey: String,
        tombstone: ChatMessageEntity
    ) {
        deleteVoiceNotePackets(sessionKey)
        insert(tombstone)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIncomingPacket(packet: IncomingPacketEntity): Long

    @Query("SELECT * FROM incoming_packets WHERE packetId = :packetId LIMIT 1")
    suspend fun getIncomingPacket(packetId: String): IncomingPacketEntity?

    @Query("SELECT * FROM incoming_packets WHERE processed = 0 ORDER BY receivedAtEpochMillis ASC, packetId ASC")
    fun observeIncomingPackets(): Flow<List<IncomingPacketEntity>>

    // SOS payloads are owned by the foreground-service alert worker. Keeping them
    // out of the chat worker prevents it from marking an alert processed before the
    // signature/freshness checks and audible alert have run.
    @Query("SELECT * FROM incoming_packets WHERE processed = 0 AND payloadType NOT IN (4, 10, 11) ORDER BY receivedAtEpochMillis ASC, packetId ASC LIMIT :limit")
    suspend fun getPendingIncomingPackets(limit: Int): List<IncomingPacketEntity>

    @Query("SELECT * FROM incoming_packets WHERE processed = 0 AND payloadType IN (4, 10, 11) ORDER BY receivedAtEpochMillis ASC, packetId ASC LIMIT :limit")
    suspend fun getPendingIncomingSosPackets(limit: Int): List<IncomingPacketEntity>

    @Query("UPDATE incoming_packets SET processed = 1 WHERE packetId = :packetId AND processed = 0")
    suspend fun markIncomingPacketProcessed(packetId: String): Int

    @Query("DELETE FROM incoming_packets WHERE processed = 1 AND receivedAtEpochMillis < :olderThan")
    suspend fun deleteOldIncomingPackets(olderThan: Long): Int

    @Query("DELETE FROM chat_messages WHERE timestampEpochMillis < :olderThan")
    suspend fun deleteOlderThan(olderThan: Long): Int
}
