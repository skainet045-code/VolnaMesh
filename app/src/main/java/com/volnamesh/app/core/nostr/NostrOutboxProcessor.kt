package com.volnamesh.app.core.nostr

import com.volnamesh.app.data.messenger.MessengerEventDao
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Dormant legacy process-scope dispatcher retained for reference only.
 * It is not injected or started by the application. Runtime retry is handled
 * exclusively by [NostrOutboxWorker] scheduled through WorkManager.
 * Do not activate this class alongside the WorkManager worker: two dispatchers
 * would race on the same durable outbox and retry metadata.
 */
@Deprecated("Dormant legacy dispatcher; use NostrOutboxWorker via WorkManager")
@Singleton
class NostrOutboxProcessor @Inject constructor(
    private val eventDao: MessengerEventDao,
    private val relayPool: NostrRelayPool
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return

        scope.launch {
            relayPool.acknowledgements.collect { ack ->
                val pending = eventDao.findOutbox(ack.eventId) ?: return@collect
                if (ack.accepted) {
                    eventDao.markOutboxAccepted(ack.eventId, System.currentTimeMillis())
                } else if (pending.status == "PENDING") {
                    val nextAttempt = System.currentTimeMillis() + retryDelayMillis(pending.attemptCount)
                    eventDao.recordOutboxAttempt(
                        eventId = ack.eventId,
                        nextAttemptAtMillis = nextAttempt,
                        lastError = "${ack.relayUrl}: ${ack.message}".take(500)
                    )
                }
            }
        }

        scope.launch {
            while (true) {
                if (relayPool.status.value == NostrConnectionStatus.CONNECTED) {
                    val now = System.currentTimeMillis()
                    eventDao.pendingOutbox(now).forEach { item ->
                        val sent = relayPool.publishEvent(item.eventJson)
                        val delay = retryDelayMillis(item.attemptCount)
                        eventDao.recordOutboxAttempt(
                            eventId = item.eventId,
                            nextAttemptAtMillis = now + delay,
                            lastError = if (sent > 0) null else "No relay WebSocket accepted the retry"
                        )
                    }
                }
                delay(POLL_INTERVAL_MILLIS)
            }
        }
    }

    private fun retryDelayMillis(attemptCount: Int): Long {
        val exponent = attemptCount.coerceIn(0, 11)
        return (INITIAL_RETRY_DELAY_MILLIS * (1L shl exponent))
            .coerceAtMost(MAX_RETRY_DELAY_MILLIS)
    }

    private companion object {
        const val POLL_INTERVAL_MILLIS = 10_000L
        const val INITIAL_RETRY_DELAY_MILLIS = 5_000L
        const val MAX_RETRY_DELAY_MILLIS = 3_600_000L
    }
}
