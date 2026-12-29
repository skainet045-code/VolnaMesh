package com.volnamesh.app.core.nostr

/**
 * Pure NIP-17/NIP-59 envelope validation. The caller is responsible for
 * verifying the outer kind-1059 event signature before invoking this helper.
 * Decryption is injected so the protocol pipeline can be tested without
 * Android Keystore while retaining the real NIP-44 implementation.
 */
internal object NostrNip17EnvelopeUnwrapper {
    fun unwrap(
        giftWrap: NostrEvent,
        ourPubkey: String,
        decrypt: (payload: String, peerPubkey: String) -> String
    ): NostrRumor? = runCatching {
        require(giftWrap.kind == GIFT_WRAP_KIND)
        require(giftWrap.tags.any { it.size >= 2 && it[0] == "p" && it[1].equals(ourPubkey, true) }) {
            "Gift wrap is not addressed to this identity"
        }

        val sealJson = decrypt(giftWrap.content, giftWrap.pubkey)
        val seal = NostrEventCodec.parseAndVerify(sealJson)
            ?: throw IllegalArgumentException("Invalid or unsigned NIP-17 seal")
        require(seal.kind == SEAL_KIND) { "Gift wrap did not contain a kind-13 seal" }
        require(seal.tags.isEmpty()) { "NIP-59 seals must not contain tags" }

        val rumorJson = decrypt(seal.content, seal.pubkey)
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

    private const val GIFT_WRAP_KIND = 1059
    private const val SEAL_KIND = 13
    private const val CHAT_MESSAGE_KIND = 14
}
