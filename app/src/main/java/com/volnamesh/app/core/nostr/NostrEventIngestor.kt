package com.volnamesh.app.core.nostr

import com.volnamesh.app.data.messenger.MessengerEventDao
import com.volnamesh.app.data.messenger.MessengerEventEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

data class NostrLegacyDirectMessage(
    val eventId: String,
    val senderPubkey: String,
    val createdAtSeconds: Long,
    val plaintext: String
)

/**
 * Verifies relay EVENT frames before caching encrypted Nostr DM envelopes.
 * This deliberately stores ciphertext only; decryption/display is a separate step.
 */
@Singleton
class NostrEventIngestor @Inject constructor(
    private val relayPool: NostrRelayPool,
    private val eventDao: MessengerEventDao,
    private val identityStore: NostrIdentityStore,
    private val nip17Processor: NostrNip17Processor
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _incomingRumors = MutableSharedFlow<NostrRumor>(replay = 64, extraBufferCapacity = 64)
    val incomingRumors = _incomingRumors.asSharedFlow()
    private val _incomingLegacyMessages = MutableSharedFlow<NostrLegacyDirectMessage>(replay = 64, extraBufferCapacity = 64)
    val incomingLegacyMessages = _incomingLegacyMessages.asSharedFlow()

    fun start() {
        scope.launch {
            relayPool.incomingMessages.collect { message ->
                ingestFrame(message)
            }
        }
        // Cache only encrypted DM envelope kinds. No plaintext note kinds are subscribed.
        val ourPublicKey = identityStore.publicKeyHex()
        relayPool.subscribe(
            subscriptionId = SUBSCRIPTION_ID,
            filterJson = JSONObject()
                .put("kinds", JSONArray().put(4).put(1059))
                .put("#p", JSONArray().put(ourPublicKey))
                .put("limit", 500)
                .toString()
        )
        // NIP-02 kind 3 is replaceable: subscribe only to our own address book.
        relayPool.subscribe(
            subscriptionId = CONTACTS_SUBSCRIPTION_ID,
            filterJson = JSONObject()
                .put("kinds", JSONArray().put(3))
                .put("authors", JSONArray().put(ourPublicKey))
                .put("limit", 1)
                .toString()
        )
    }

    private suspend fun ingestFrame(message: NostrRelayMessage) {
        val frame = runCatching { JSONArray(message.payload) }.getOrNull() ?: return
        if (frame.length() < 3 || frame.optString(0) != "EVENT") return
        val eventObject = frame.optJSONObject(2) ?: return
        val event = NostrEventCodec.parseAndVerify(eventObject.toString()) ?: return
        val ourPublicKey = identityStore.publicKeyHex()
        if (event.kind == CONTACT_LIST_KIND) {
            val contacts = NostrContactListParser.parseVerified(event, ourPublicKey) ?: return
            eventDao.replaceContactListIfNewer(
                authorPubkey = ourPublicKey,
                eventId = event.id,
                createdAtSeconds = event.createdAtSeconds,
                contacts = contacts
            )
            return
        }
        if (event.kind !in ENCRYPTED_DM_KINDS) return
        if (event.tags.none { it.size >= 2 && it[0] == "p" && it[1].equals(ourPublicKey, ignoreCase = true) }) return

        val tagsJson = JSONArray().also { outer ->
            event.tags.forEach { tag ->
                outer.put(JSONArray().also { inner ->
                    tag.forEach { value -> inner.put(value) }
                })
            }
        }.toString()

        val insertedRowId = eventDao.insert(
            MessengerEventEntity(
                eventId = event.id,
                pubkey = event.pubkey,
                createdAtSeconds = event.createdAtSeconds,
                kind = event.kind,
                encryptedContent = event.content,
                tagsJson = tagsJson,
                relayUrl = message.relayUrl
            )
        )
        // Room's IGNORE strategy returns -1 when this event ID was already cached.
        // A relay may deliver the same event through several connections; decrypt
        // and emit a rumor only once, after the first durable inbox insertion.
        if (insertedRowId == -1L) return

        // NIP-17 plaintext is emitted only in memory. The Room inbox remains ciphertext-only.
        if (event.kind == NIP17_GIFT_WRAP_KIND) {
            nip17Processor.unwrap(event)?.let(_incomingRumors::tryEmit)
        } else if (event.kind == NIP04_KIND) {
            // NIP-04 is legacy and unauthenticated at the content layer. The outer
            // NIP-01 signature is verified above; plaintext is never written to Room.
            runCatching { identityStore.decryptLegacyMessage(event.content, event.pubkey) }
                .getOrNull()
                ?.let { plaintext ->
                    _incomingLegacyMessages.tryEmit(
                        NostrLegacyDirectMessage(event.id, event.pubkey, event.createdAtSeconds, plaintext)
                    )
                }
        }
    }

    private companion object {
        const val SUBSCRIPTION_ID = "volnamesh-encrypted-dm-cache"
        const val CONTACTS_SUBSCRIPTION_ID = "volnamesh-nip02-contacts"
        const val CONTACT_LIST_KIND = 3
        const val NIP04_KIND = 4
        const val NIP17_GIFT_WRAP_KIND = 1059
        val ENCRYPTED_DM_KINDS = setOf(NIP04_KIND, NIP17_GIFT_WRAP_KIND)
    }
}
