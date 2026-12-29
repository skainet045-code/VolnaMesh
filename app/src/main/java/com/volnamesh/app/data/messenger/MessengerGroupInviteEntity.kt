package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A verified, locally pending invitation. It is not membership until accepted. */
@Entity(
    tableName = "msg_group_invites",
    indices = [Index(value = ["groupId"]), Index(value = ["creatorPubkey", "createdAtSeconds"])]
)
data class MessengerGroupInviteEntity(
    @PrimaryKey val inviteId: String,
    val groupId: String,
    val title: String,
    val creatorPubkey: String,
    val inviteePubkey: String,
    val createdAtSeconds: Long,
    val status: String
)
