package com.volnamesh.app.data.chat

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable encrypted ingress queue. The original wire packet is retained unchanged
 * until a UI/domain consumer has processed it.
 */
@Entity(
    tableName = "incoming_packets",
    indices = [Index(value = ["receivedAtEpochMillis"])]
)
data class IncomingPacketEntity(
    @PrimaryKey val packetId: String,
    val ingress: String,
    val receivedAtEpochMillis: Long,
    @ColumnInfo(defaultValue = "0") val payloadType: Int,
    val encodedPacket: ByteArray,
    @ColumnInfo(defaultValue = "0") val processed: Boolean = false
)
