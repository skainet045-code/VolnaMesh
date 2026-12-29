package com.volnamesh.app.data.messenger

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Local group metadata only. This table does not imply that a group can already
 * send or receive network messages; membership and message transport are separate stages.
 */
@Entity(
    tableName = "msg_groups",
    indices = [Index(value = ["updatedAtMillis"])]
)
data class MessengerGroupEntity(
    @PrimaryKey val groupId: String,
    val title: String,
    val creatorPubkey: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    @ColumnInfo(defaultValue = "1") val membershipRevision: Long = 1L,
    @ColumnInfo(defaultValue = "1") val localMembershipActive: Boolean = true
)
