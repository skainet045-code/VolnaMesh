package com.volnamesh.app.core.nostr

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.volnamesh.app.data.messenger.MessengerEventDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Durable retry worker for already-signed NIP-17 gift-wrap events.
 * Relay OK means relay acceptance only, never recipient delivery.
 */
@HiltWorker
class NostrOutboxWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val eventDao: MessengerEventDao,
    private val relayPool: NostrRelayPool
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        relayPool.start()
        val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            relayPool.status.first { it == NostrConnectionStatus.CONNECTED }
        } != null
        if (!connected) return Result.retry()

        val now = System.currentTimeMillis()
        val pending = eventDao.pendingOutbox(now)
        if (pending.isEmpty()) return Result.success()

        var hadTransientFailure = false
        for (item in pending) {
            // Subscribe before publishing so a fast relay OK cannot be missed.
            val ackWaiter = kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext).asyncAck(item.eventId)
            val sent = relayPool.publishEvent(item.eventJson)
            if (sent <= 0) {
                ackWaiter.cancel()
                eventDao.recordOutboxAttempt(
                    item.eventId,
                    System.currentTimeMillis() + retryDelayMillis(item.attemptCount),
                    "No connected relay accepted the WebSocket send"
                )
                hadTransientFailure = true
                continue
            }

            val ack = withTimeoutOrNull(ACK_TIMEOUT_MS) { ackWaiter.await() }
            if (ack?.accepted == true) {
                eventDao.markOutboxAccepted(item.eventId, System.currentTimeMillis())
            } else {
                val error = when {
                    ack == null -> "Timed out waiting for relay OK"
                    else -> "${ack.relayUrl}: ${ack.message}".take(500)
                }
                eventDao.recordOutboxAttempt(
                    item.eventId,
                    System.currentTimeMillis() + retryDelayMillis(item.attemptCount),
                    error
                )
                hadTransientFailure = true
            }
        }
        return if (hadTransientFailure) Result.retry() else Result.success()
    }

    private fun kotlinx.coroutines.CoroutineScope.asyncAck(eventId: String) =
        kotlinx.coroutines.async {
            relayPool.acknowledgements.first { it.eventId == eventId }
        }

    private fun retryDelayMillis(attemptCount: Int): Long {
        val exponent = attemptCount.coerceIn(0, 11)
        return (5_000L * (1L shl exponent)).coerceAtMost(3_600_000L)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val ACK_TIMEOUT_MS = 12_000L
    }
}
