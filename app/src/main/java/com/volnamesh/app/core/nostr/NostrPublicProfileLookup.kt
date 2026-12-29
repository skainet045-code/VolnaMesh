package com.volnamesh.app.core.nostr

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class NostrPublicProfile(
    val pubkeyHex: String,
    val npub: String,
    val nickname: String,
    val about: String,
    val eventId: String,
    val updatedAtSeconds: Long
)

/** Decodes public kind-0 metadata only after the caller has verified the event signature. */
object NostrPublicProfileCodec {
    fun fromVerifiedEvent(event: NostrEvent): NostrPublicProfile? {
        if (event.kind != PROFILE_METADATA_KIND ||
            !event.pubkey.matches(Regex("[0-9a-f]{64}")) ||
            !event.id.matches(Regex("[0-9a-f]{64}")) ||
            event.createdAtSeconds < 0L
        ) return null

        return runCatching {
            val json = JSONObject(event.content)
            val nickname = json.optString("display_name")
                .ifBlank { json.optString("name") }
                .trim()
                .take(MAX_NICKNAME_LENGTH)
            if (nickname.isBlank()) return null
            val about = json.optString("about").trim().take(MAX_ABOUT_LENGTH)
            NostrPublicProfile(
                pubkeyHex = event.pubkey,
                npub = NostrBech32.encodeNpub(event.pubkey.hexToBytes()),
                nickname = nickname,
                about = about,
                eventId = event.id,
                updatedAtSeconds = event.createdAtSeconds
            )
        }.getOrNull()
    }

    private fun String.hexToBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private const val PROFILE_METADATA_KIND = 0
    private const val MAX_NICKNAME_LENGTH = 64
    private const val MAX_ABOUT_LENGTH = 160
}

/**
 * Resolves an npub/hex public key through the user's configured free Nostr relays.
 * The lookup never contacts a VolnaMesh-owned server and never sends private key material.
 */
@Singleton
class NostrPublicProfileLookup @Inject constructor(
    private val relayPool: NostrRelayPool
) {
    suspend fun lookup(
        publicKey: String,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS
    ): NostrPublicProfile? {
        require(timeoutMillis in 1L..30_000L) { "Profile lookup timeout must be 1–30000 ms" }
        val pubkeyHex = normalizePublicKey(publicKey) ?: return null
        val subscriptionId = "profile_" + UUID.randomUUID().toString().replace("-", "")

        return coroutineScope {
            // Install the collector before REQ so a fast relay response cannot be missed.
            val response = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(timeoutMillis) {
                    relayPool.incomingMessages.first { message ->
                        val frame = runCatching { JSONArray(message.payload) }.getOrNull()
                        if (frame == null || frame.length() < 3 ||
                            frame.optString(0) != "EVENT" ||
                            frame.optString(1) != subscriptionId
                        ) {
                            false
                        } else {
                            val eventJson = frame.optJSONObject(2)?.toString() ?: return@first false
                            val event = NostrEventCodec.parseAndVerify(eventJson)
                            event?.kind == 0 && event.pubkey == pubkeyHex
                        }
                    }
                }
            }

            try {
                relayPool.subscribe(
                    subscriptionId,
                    JSONObject()
                        .put("kinds", JSONArray().put(0))
                        .put("authors", JSONArray().put(pubkeyHex))
                        .put("limit", 1)
                        .toString()
                )
                val message = response.await() ?: return@coroutineScope null
                val frame = JSONArray(message.payload)
                val eventJson = frame.optJSONObject(2)?.toString() ?: return@coroutineScope null
                NostrEventCodec.parseAndVerify(eventJson)
                    ?.let(NostrPublicProfileCodec::fromVerifiedEvent)
            } finally {
                response.cancel()
                relayPool.closeSubscription(subscriptionId)
            }
        }
    }

    private fun normalizePublicKey(value: String): String? {
        val normalized = value.trim()
        if (normalized.matches(HEX_PUBKEY)) return normalized.lowercase()
        return runCatching { NostrBech32.decodeNpub(normalized).toHex() }.getOrNull()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        val HEX_PUBKEY = Regex("[0-9a-fA-F]{64}")
        const val DEFAULT_TIMEOUT_MILLIS = 8_000L
    }
}
