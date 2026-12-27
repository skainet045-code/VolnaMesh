package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Locally encrypted chat history. encryptedText is AES-GCM ciphertext, never plaintext. */
@Entity(
    tableName = "msg_history",
    indices = [
        Index(value = ["peerPubkey", "createdAtSeconds"]),
        Index(value = ["createdAtSeconds"])
    ]
)
data class MessengerHistoryEntity(
    @PrimaryKey val messageId: String,
    val peerPubkey: String,
    val createdAtSeconds: Long,
    val outgoing: Boolean,
    val encryptedText: String
)
