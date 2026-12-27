package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Last accepted replaceable kind-3 event for the local identity. */
@Entity(tableName = "msg_contact_sync_state")
data class MessengerContactSyncStateEntity(
    @PrimaryKey val authorPubkey: String,
    val lastCreatedAtSeconds: Long,
    val lastEventId: String
)
