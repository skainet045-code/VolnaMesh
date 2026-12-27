package com.volnamesh.app.core.nostr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first

/**
 * Installs the positive-ACK collector synchronously before the caller publishes.
 * This prevents a fast relay OK from being emitted before collection starts.
 */
internal fun CoroutineScope.listenForPositiveRelayAck(
    acknowledgements: SharedFlow<NostrRelayAck>,
    eventId: String
): Deferred<NostrRelayAck> = async(start = CoroutineStart.UNDISPATCHED) {
    acknowledgements.first { it.eventId == eventId && it.accepted }
}
