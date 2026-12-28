package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Locally maintained block list; it is intentionally separate from NIP-02 follows. */
@Entity(tableName = "msg_contact_blocks")
data class MessengerContactBlockEntity(
    @PrimaryKey val pubkey: String,
    val createdAtMillis: Long,
    val reason: String? = null
)
