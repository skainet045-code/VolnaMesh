package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.Index

/**
 * One locally encrypted group epoch key. encryptedKey must be ciphertext produced
 * by NostrIdentityStore.encryptLocalHistory; raw AES key bytes are never persisted.
 */
@Entity(
    tableName = "msg_group_epoch_keys",
    primaryKeys = ["groupId", "epoch"],
    indices = [Index(value = ["groupId", "createdAtMillis"])]
)
data class MessengerGroupEpochKeyEntity(
    val groupId: String,
    val epoch: Long,
    val rosterHash: String,
    val encryptedKey: String,
    val createdAtMillis: Long
)
