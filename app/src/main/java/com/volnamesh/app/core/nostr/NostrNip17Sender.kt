package com.volnamesh.app.core.nostr

import com.volnamesh.app.data.messenger.MessengerEventDao
import com.volnamesh.app.data.messenger.MessengerEventEntity
import com.volnamesh.app.data.messenger.MessengerOutboxEntity
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope

data class NostrSendResult(
    val eventId: String,
    val relaysAccepted: Int
)

/**
 * NIP-17 / NIP-59 direct-message sender.
 *
 * Builds an unsigned kind-14 rumor, a sender-signed kind-13 seal, then a
 * separately signed kind-1059 gift wrap using a fresh ephemeral key per send.
 */
@Singleton
class NostrNip17Sender @Inject constructor(
    private val identityStore: NostrIdentityStore,
    private val nip44: NostrNip44,
    private val relayPool: NostrRelayPool,
    private val eventDao: MessengerEventDao
) {
    private val random = SecureRandom()

    suspend fun sendMessage(recipientPublicKeyHex: String, plaintext: String): NostrSendResult {
        require(recipientPublicKeyHex.matches(HEX_32)) { "Recipient public key must be 32-byte hex" }
        require(plaintext.isNotBlank()) { "Message cannot be empty" }
        require(plaintext.toByteArray(Charsets.UTF_8).size <= MAX_MESSAGE_BYTES) { "Message is too large" }

        val recipient = recipientPublicKeyHex.lowercase()
        val senderPubkey = identityStore.publicKeyHex()
        require(recipient != senderPubkey) { "Sending a direct message to your own identity is not supported" }
        val now = System.currentTimeMillis() / 1000L

        // NIP-17 rumor: kind 14 is intentionally unsigned and never published directly.
        val rumor = unsignedEventJson(
            pubkey = senderPubkey,
            createdAt = now,
            kind = CHAT_MESSAGE_KIND,
            tags = listOf(listOf("p", recipient)),
            content = plaintext
        )

        // Seal is signed by the long-lived sender identity and has no tags.
        val sealContent = identityStore.encryptMessage(rumor, recipient)
        val seal = NostrEventCodec.encodeSigned(
            pubkeyHex = senderPubkey,
            createdAtSeconds = NostrTimestampRandomizer.randomize(
                now,
                random.nextInt(NostrTimestampRandomizer.MAX_RANDOMIZATION_SECONDS + 1)
            ),
            kind = SEAL_KIND,
            tags = emptyList(),
            content = sealContent,
            signEventId = identityStore::signEventId
        )

        // Gift wrap uses a fresh ephemeral secp256k1 identity for every message.
        val ephemeralSecret = generateSecret()
        val ephemeralPubkey = NostrSchnorr.publicKey(ephemeralSecret).toHex()
        val recipientBytes = recipient.hexToBytes()
        val giftConversationKey = nip44.conversationKey(ephemeralSecret, recipientBytes)
        val giftContent = nip44.encrypt(seal, giftConversationKey)
        val randomizedTimestamp = NostrTimestampRandomizer.randomize(
            now,
            random.nextInt(NostrTimestampRandomizer.MAX_RANDOMIZATION_SECONDS + 1)
        )
        val giftWrap = NostrEventCodec.encodeSigned(
            pubkeyHex = ephemeralPubkey,
            createdAtSeconds = randomizedTimestamp,
            kind = GIFT_WRAP_KIND,
            tags = listOf(listOf("p", recipient)),
            content = giftContent
        ) { eventId ->
            NostrSchnorr.sign(eventId, ephemeralSecret, ByteArray(32).also(random::nextBytes))
        }

        val parsedGiftWrap = NostrEventCodec.parseAndVerify(giftWrap)
            ?: error("Locally generated NIP-59 gift wrap failed verification")
        // Persist the complete signed ciphertext envelope BEFORE network I/O.
        // The durable outbox retries this exact JSON/event ID after reconnect.
        eventDao.insertOutbox(
            MessengerOutboxEntity(
                eventId = parsedGiftWrap.id,
                recipientPubkey = recipient,
                eventJson = giftWrap,
                createdAtMillis = System.currentTimeMillis(),
                // Keep the dispatcher from racing the first foreground publish.
                // If the process dies before publish, the next app launch still retries it.
                nextAttemptAtMillis = System.currentTimeMillis() + INITIAL_OUTBOX_GRACE_MILLIS
            )
        )

        // Register the ACK collector synchronously before publishEvent can emit a fast OK.
        val acknowledged = coroutineScope {
            val ackWaiter = listenForPositiveRelayAck(relayPool.acknowledgements, parsedGiftWrap.id)
            val relaySends = relayPool.publishEvent(giftWrap)
            if (relaySends <= 0) {
                ackWaiter.cancel()
                eventDao.recordOutboxAttempt(
                    eventId = parsedGiftWrap.id,
                    nextAttemptAtMillis = System.currentTimeMillis() + NO_RELAY_RETRY_MILLIS,
                    lastError = "No connected relay accepted the WebSocket send"
                )
                false
            } else {
                val ack = withTimeoutOrNull(RELAY_ACK_TIMEOUT_MILLIS) { ackWaiter.await() }
                if (ack != null) {
                    eventDao.markOutboxAccepted(parsedGiftWrap.id, System.currentTimeMillis())
                    true
                } else {
                    ackWaiter.cancel()
                    eventDao.recordOutboxAttempt(
                        eventId = parsedGiftWrap.id,
                        nextAttemptAtMillis = System.currentTimeMillis() + ACK_RETRY_MILLIS,
                        lastError = "No positive relay OK received before timeout"
                    )
                    false
                }
            }
        }
        val relaysAccepted = if (acknowledged) 1 else 0

        // Keep the outgoing encrypted envelope in the messenger event cache.
        eventDao.insert(
            MessengerEventEntity(
                eventId = parsedGiftWrap.id,
                pubkey = parsedGiftWrap.pubkey,
                createdAtSeconds = parsedGiftWrap.createdAtSeconds,
                kind = parsedGiftWrap.kind,
                encryptedContent = parsedGiftWrap.content,
                tagsJson = "[[\"p\",\"$recipient\"]]",
                relayUrl = null
            )
        )
        return NostrSendResult(parsedGiftWrap.id, relaysAccepted)
    }

    private fun unsignedEventJson(
        pubkey: String,
        createdAt: Long,
        kind: Int,
        tags: List<List<String>>,
        content: String
    ): String {
        val id = NostrEventCodec.eventId(pubkey, createdAt, kind, tags, content)
        return org.json.JSONObject()
            .put("id", id)
            .put("pubkey", pubkey)
            .put("created_at", createdAt)
            .put("kind", kind)
            .put("tags", org.json.JSONArray().also { outer ->
                tags.forEach { tag ->
                    outer.put(org.json.JSONArray().also { inner -> tag.forEach(inner::put) })
                }
            })
            .put("content", content)
            .toString()
    }

    private fun generateSecret(): ByteArray {
        val secret = ByteArray(32)
        do {
            random.nextBytes(secret)
        } while (runCatching { NostrSchnorr.publicKey(secret) }.isFailure)
        return secret
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        const val CHAT_MESSAGE_KIND = 14
        const val SEAL_KIND = 13
        const val GIFT_WRAP_KIND = 1059
        const val MAX_MESSAGE_BYTES = 65_535
        const val RELAY_ACK_TIMEOUT_MILLIS = 6_000L
        const val INITIAL_OUTBOX_GRACE_MILLIS = 60_000L
        const val NO_RELAY_RETRY_MILLIS = 5_000L
        const val ACK_RETRY_MILLIS = 30_000L
        val HEX_32 = Regex("[0-9a-fA-F]{64}")
    }
}
