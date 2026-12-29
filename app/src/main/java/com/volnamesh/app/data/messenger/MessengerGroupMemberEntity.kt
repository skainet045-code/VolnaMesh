package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** Local roster entry. Public keys, not nicknames, are the stable member identifiers. */
@Entity(
    tableName = "msg_group_members",
    primaryKeys = ["groupId", "pubkey"],
    foreignKeys = [
        ForeignKey(
            entity = MessengerGroupEntity::class,
            parentColumns = ["groupId"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["pubkey"])]
)
data class MessengerGroupMemberEntity(
    val groupId: String,
    val pubkey: String,
    val role: String,
    val addedAtMillis: Long
)
