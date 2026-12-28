package com.volnamesh.app.core.nostr

import com.volnamesh.app.core.nostr.DefaultNetworkConfig.normalizeRelayUrl
import com.volnamesh.app.data.messenger.MessengerContactEntity

/**
 * Parses a NIP-02 kind-3 event after NIP-01 ID/signature verification.
 * Only the local identity's own list is suitable as this device's address book.
 */
object NostrContactListParser {
    private val PUBKEY_HEX = Regex("[0-9a-f]{64}")

    fun parseVerified(event: NostrEvent, localPubkeyHex: String): List<MessengerContactEntity>? {
        if (event.kind != CONTACT_LIST_KIND) return null
        val local = localPubkeyHex.lowercase()
        if (!PUBKEY_HEX.matches(local) || event.pubkey != local) return null

        val contacts = linkedMapOf<String, MessengerContactEntity>()
        for (tag in event.tags) {
            if (tag.firstOrNull() != "p") continue
            if (tag.size < 2) return null
            val pubkey = tag[1].lowercase()
            if (!PUBKEY_HEX.matches(pubkey)) return null

            val relayHint = tag.getOrNull(2)
                ?.takeIf(String::isNotBlank)
                ?.let(::normalizeRelayUrl)
            val petname = tag.getOrNull(3)?.takeIf(String::isNotBlank)
            contacts.putIfAbsent(
                pubkey,
                MessengerContactEntity(
                    pubkey = pubkey,
                    relayHint = relayHint,
                    petname = petname,
                    updatedAtSeconds = event.createdAtSeconds,
                    sourceEventId = event.id
                )
            )
        }
        return contacts.values.toList()
    }

    private const val CONTACT_LIST_KIND = 3
}
