package com.volnamesh.app.core.nostr

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.hilt.work.HiltWorker
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.WorkerFactory
import dagger.hilt.android.EntryPointAccessors
import com.volnamesh.app.core.nostr.NostrOutboxWorkerEntryPoint
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Durable retry worker for already-signed NIP-17 gift-wrap events.
 * Relay OK means relay acceptance only, never recipient delivery.
 */
class NostrOutboxWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(
            applicationContext,
            NostrOutboxWorkerEntryPoint::class.java
        )
        val eventDao = deps.messengerEventDao()
        val relayPool = deps.nostrRelayPool()
        relayPool.start()

        val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            relayPool.status.first { it == NostrConnectionStatus.CONNECTED }
        } != null
        if (!connected) return Result.retry()

        val pending = eventDao.pendingOutbox(System.currentTimeMillis())
        if (pending.isEmpty()) return Result.success()

        var hadTransientFailure = false
        for (item in pending) {
            val accepted = coroutineScope {
                // Start collecting before publish to avoid missing a fast relay OK.
                val ackWaiter = async {
                    relayPool.acknowledgements.first { it.eventId == item.eventId }
                }
                val sent = relayPool.publishEvent(item.eventJson)
                if (sent <= 0) {
                    ackWaiter.cancel()
                    false
                } else {
                    val ack = withTimeoutOrNull(ACK_TIMEOUT_MS) { ackWaiter.await() }
                    if (ack?.accepted == true) {
                        eventDao.markOutboxAccepted(item.eventId, System.currentTimeMillis())
                        true
                    } else {
                        val error = if (ack == null) {
                            "Timed out waiting for relay OK"
                        } else {
                            "${ack.relayUrl}: ${ack.message}".take(500)
                        }
                        eventDao.recordOutboxAttempt(
                            item.eventId,
                            System.currentTimeMillis() + retryDelayMillis(item.attemptCount),
                            error
                        )
                        false
                    }
                }
            }
            if (!accepted) {
                // A failed WebSocket send is also persisted as a retryable attempt.
                if (eventDao.findOutbox(item.eventId)?.lastError == null) {
                    eventDao.recordOutboxAttempt(
                        item.eventId,
                        System.currentTimeMillis() + retryDelayMillis(item.attemptCount),
                        "No connected relay accepted the WebSocket send"
                    )
                }
                hadTransientFailure = true
            }
        }
        return if (hadTransientFailure) Result.retry() else Result.success()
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
