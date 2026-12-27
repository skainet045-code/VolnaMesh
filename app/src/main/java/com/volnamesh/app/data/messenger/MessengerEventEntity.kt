package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Nostr event cache. The content column must contain ciphertext only;
 * decrypted message text is kept in memory and never persisted here.
 */
@Entity(
    tableName = "msg_events",
    indices = [
        Index(value = ["pubkey", "createdAtSeconds"]),
        Index(value = ["createdAtSeconds"])
    ]
)
data class MessengerEventEntity(
    @PrimaryKey val eventId: String,
    val pubkey: String,
    val createdAtSeconds: Long,
    val kind: Int,
    val encryptedContent: String,
    val tagsJson: String,
    val relayUrl: String?
)
