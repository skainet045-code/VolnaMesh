package com.volnamesh.app.core.nostr

import javax.inject.Inject
import javax.inject.Singleton

data class NostrProfilePublishResult(
    val eventId: String,
    /** Number of connected relay WebSockets to which the EVENT frame was handed. */
    val relaySendAttempts: Int
)

/**
 * Publishes the user's public nickname as a replaceable NIP-01 kind-0 event.
 *
 * A positive relaySendAttempts value is not proof of relay acceptance or peer delivery;
 * callers must observe NostrRelayPool acknowledgements for relay-level status.
 */
@Singleton
class NostrProfilePublisher @Inject constructor(
    private val identityStore: NostrIdentityStore,
    private val relayPool: NostrRelayPool
) {
    fun publishNickname(nickname: String, about: String = ""): NostrProfilePublishResult {
        val content = NostrProfileMetadata.encode(nickname, about)
        val publicKey = identityStore.publicKeyHex()
        val createdAt = System.currentTimeMillis() / 1_000L
        val eventJson = NostrEventCodec.encodeSigned(
            pubkeyHex = publicKey,
            createdAtSeconds = createdAt,
            kind = PROFILE_METADATA_KIND,
            tags = emptyList(),
            content = content,
            signEventId = identityStore::signEventId
        )
        val eventId = NostrEventCodec.eventId(
            pubkeyHex = publicKey,
            createdAtSeconds = createdAt,
            kind = PROFILE_METADATA_KIND,
            tags = emptyList(),
            content = content
        )
        return NostrProfilePublishResult(
            eventId = eventId,
            relaySendAttempts = relayPool.publishEvent(eventJson)
        )
    }

    private companion object {
        const val PROFILE_METADATA_KIND = 0
    }
}
