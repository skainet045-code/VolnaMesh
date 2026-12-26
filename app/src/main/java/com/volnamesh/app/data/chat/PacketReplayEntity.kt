package com.volnamesh.app.data.chat

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Stores only a SHA-256 fingerprint of an encrypted packet and its local observation time.
 * No plaintext message, key material, or raw packet payload is persisted here.
 */
@Entity(
    tableName = "packet_replay",
    indices = [Index(value = ["lastSeenEpochMillis"])]
)
data class PacketReplayEntity(
    @PrimaryKey val fingerprint: String,
    val lastSeenEpochMillis: Long
)
