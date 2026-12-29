package com.volnamesh.app.core.nostr

import javax.inject.Inject
import javax.inject.Singleton

/** A validated, deliberately unsigned NIP-59 rumor. Never persist its plaintext content. */
data class NostrRumor(
    val id: String,
    val pubkey: String,
    val createdAtSeconds: Long,
    val kind: Int,
    val tags: List<List<String>>,
    val content: String
)

/**
 * NIP-17 / NIP-59 unwrap pipeline.
 *
 * The caller must pass a NIP-01-verified kind-1059 event. The inner kind-13
 * seal is independently signature-verified before its content is decrypted.
 */
@Singleton
class NostrNip17Processor @Inject constructor(
    private val identityStore: NostrIdentityStore
) {
    fun unwrap(giftWrap: NostrEvent): NostrRumor? = runCatching {
        NostrNip17EnvelopeUnwrapper.unwrap(
            giftWrap = giftWrap,
            ourPubkey = identityStore.publicKeyHex(),
            decrypt = identityStore::decryptMessage
        )
    }.getOrNull()
}
