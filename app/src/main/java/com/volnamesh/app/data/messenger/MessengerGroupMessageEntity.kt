package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Locally encrypted group text. The network envelope is never stored as plaintext here. */
@Entity(
    tableName = "msg_group_messages",
    indices = [Index(value = ["groupId", "createdAtSeconds"]), Index(value = ["senderPubkey"])]
)
data class MessengerGroupMessageEntity(
    @PrimaryKey val messageId: String,
    val groupId: String,
    val senderPubkey: String,
    val createdAtSeconds: Long,
    val outgoing: Boolean,
    val encryptedText: String
)
