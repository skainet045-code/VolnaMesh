package com.volnamesh.app.data.chat

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Only encrypted wire packets are persisted; message plaintext never enters Room. */
@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["packetId"], unique = true),
        Index(value = ["channelId", "timestampEpochMillis"]),
        Index(value = ["conversationId", "timestampEpochMillis"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packetId: String,
    val channelId: Int,
    val senderId: String,
    val recipientId: String,
    val conversationId: String,
    val payloadType: Int,
    val timestampEpochMillis: Long,
    val encodedPacket: ByteArray,
    val routeLabel: String
)
