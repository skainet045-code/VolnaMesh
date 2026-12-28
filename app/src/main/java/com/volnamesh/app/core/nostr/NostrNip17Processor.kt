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
        require(giftWrap.kind == GIFT_WRAP_KIND)
        val ourPubkey = identityStore.publicKeyHex()
        require(giftWrap.tags.any { it.size >= 2 && it[0] == "p" && it[1].equals(ourPubkey, true) }) {
            "Gift wrap is not addressed to this identity"
        }

        // Gift-wrap encryption is addressed to our identity and uses the
        // wrapper's one-time public key as the ECDH peer.
        val sealJson = identityStore.decryptMessage(giftWrap.content, giftWrap.pubkey)
        val seal = NostrEventCodec.parseAndVerify(sealJson)
            ?: throw IllegalArgumentException("Invalid or unsigned NIP-17 seal")
        require(seal.kind == SEAL_KIND) { "Gift wrap did not contain a kind-13 seal" }
        require(seal.tags.isEmpty()) { "NIP-59 seals must not contain tags" }

        // Seal encryption uses the real sender's public key.
        val rumorJson = identityStore.decryptMessage(seal.content, seal.pubkey)
        val rumor = NostrRumorCodec.parse(rumorJson)
            ?: throw IllegalArgumentException("Invalid NIP-59 rumor")
        require(rumor.pubkey == seal.pubkey) {
            "NIP-17 sender pubkey does not match the seal signer"
        }
        require(rumor.kind == CHAT_MESSAGE_KIND) {
            "Unsupported NIP-17 rumor kind: ${rumor.kind}"
        }
        require(rumor.tags.any { it.size >= 2 && it[0] == "p" && it[1].equals(ourPubkey, true) }) {
            "Rumor is not addressed to this identity"
        }
        rumor
    }.getOrNull()


    private companion object {
        const val GIFT_WRAP_KIND = 1059
        const val SEAL_KIND = 13
        const val CHAT_MESSAGE_KIND = 14
        const val MAX_RUMOR_JSON_CHARS = 1_048_576
        val HEX_32 = Regex("[0-9a-f]{64}")
    }
}
