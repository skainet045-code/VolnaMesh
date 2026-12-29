package com.volnamesh.app.data.messenger

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Durable NIP-17 outbox. eventJson is the complete signed kind-1059 envelope;
 * its content is ciphertext. Retries MUST republish this exact event so its
 * event ID and signature remain stable across process restarts.
 */
@Entity(
    tableName = "msg_outbox",
    indices = [Index(value = ["status", "nextAttemptAtMillis"])]
)
data class MessengerOutboxEntity(
    @PrimaryKey val eventId: String,
    val recipientPubkey: String,
    val eventJson: String,
    val createdAtMillis: Long,
    val status: String = STATUS_PENDING,
    val attemptCount: Int = 0,
    val nextAttemptAtMillis: Long = 0L,
    val lastError: String? = null,
    val acceptedAtMillis: Long? = null
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_ACCEPTED = "ACCEPTED"
    }
}


/** Aggregated durable outbox state for the messenger status panel. */
data class MessengerOutboxStatusCount(
    val status: String,
    val count: Int
)
