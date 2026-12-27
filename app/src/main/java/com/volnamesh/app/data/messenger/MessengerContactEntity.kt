package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A contact from this identity's verified NIP-02 kind-3 list. */
@Entity(
    tableName = "msg_contacts",
    indices = [Index(value = ["petname"])]
)
data class MessengerContactEntity(
    @PrimaryKey val pubkey: String,
    val relayHint: String?,
    val petname: String?,
    val updatedAtSeconds: Long,
    val sourceEventId: String
)
