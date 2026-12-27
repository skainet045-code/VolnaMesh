package com.volnamesh.app.core.nostr

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class NostrRelayAckAwaiterTest {
    @Test
    fun collectorIsReadyBeforeImmediatePositiveAck() = runBlocking {
        val acknowledgements = MutableSharedFlow<NostrRelayAck>(extraBufferCapacity = 1)
        val waiter = listenForPositiveRelayAck(acknowledgements, EVENT_ID)

        // Simulates a relay returning OK immediately after publishEvent().
        acknowledgements.emit(NostrRelayAck(RELAY_URL, EVENT_ID, true, "accepted"))

        val ack = withTimeout(1_000L) { waiter.await() }
        assertEquals(EVENT_ID, ack.eventId)
        assertEquals(true, ack.accepted)
    }

    @Test
    fun negativeAckDoesNotCompletePositiveAckWaiter() = runBlocking {
        val acknowledgements = MutableSharedFlow<NostrRelayAck>(extraBufferCapacity = 2)
        val waiter = listenForPositiveRelayAck(acknowledgements, EVENT_ID)

        acknowledgements.emit(NostrRelayAck(RELAY_URL, EVENT_ID, false, "rejected"))
        acknowledgements.emit(NostrRelayAck(RELAY_URL, EVENT_ID, true, "accepted"))

        val ack = withTimeout(1_000L) { waiter.await() }
        assertEquals(true, ack.accepted)
    }

    private companion object {
        const val EVENT_ID = "a".repeat(64)
        const val RELAY_URL = "wss://relay.example"
    }
}
