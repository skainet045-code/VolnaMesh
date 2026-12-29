package com.volnamesh.app.core.nostr

import java.util.Base64
import org.json.JSONObject

/**
 * Pairwise NIP-17 envelope carrying one shared AES-256 group epoch key.
 * The outer NIP-17 sender must already be authenticated before decode is called.
 */
data class NostrGroupEpochKeyEnvelope(
    val groupId: String,
    val creatorPubkey: String,
    val recipientPubkey: String,
    val epoch: Long,
    val rosterHash: String,
    val keyBase64: String,
    val createdAtSeconds: Long
)

object NostrGroupEpochKeyCodec {
    private const val PROTOCOL = "volnamesh.group.epoch-key"
    private const val VERSION = 1
    private val HEX_32 = Regex("[0-9a-f]{64}")

    fun encode(envelope: NostrGroupEpochKeyEnvelope): String {
        validate(envelope)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("group_id", envelope.groupId)
            .put("creator", envelope.creatorPubkey)
            .put("recipient", envelope.recipientPubkey)
            .put("epoch", envelope.epoch)
            .put("roster_hash", envelope.rosterHash)
            .put("key", envelope.keyBase64)
            .put("created_at", envelope.createdAtSeconds)
            .toString()
    }

    /**
     * Accept only a key from the authenticated creator, addressed to this device,
     * and bound to the exact membership epoch and canonical roster digest supplied
     * by the already-verified roster snapshot.
     */
    fun decode(
        content: String,
        authenticatedSenderPubkey: String,
        localRecipientPubkey: String,
        expectedGroupId: String,
        expectedEpoch: Long,
        expectedRosterHash: String
    ): NostrGroupEpochKeyEnvelope? = runCatching {
        require(authenticatedSenderPubkey.matches(HEX_32))
        require(localRecipientPubkey.matches(HEX_32))
        require(expectedGroupId.matches(HEX_32))
        require(expectedEpoch > 0)
        require(expectedRosterHash.matches(HEX_32))
        val json = JSONObject(content)
        require(json.getString("protocol") == PROTOCOL)
        require(json.getInt("version") == VERSION)
        val envelope = NostrGroupEpochKeyEnvelope(
            groupId = json.getString("group_id"),
            creatorPubkey = json.getString("creator"),
            recipientPubkey = json.getString("recipient"),
            epoch = json.getLong("epoch"),
            rosterHash = json.getString("roster_hash"),
            keyBase64 = json.getString("key"),
            createdAtSeconds = json.getLong("created_at")
        )
        validate(envelope)
        require(envelope.creatorPubkey == authenticatedSenderPubkey.lowercase())
        require(envelope.recipientPubkey == localRecipientPubkey.lowercase())
        require(envelope.groupId == expectedGroupId.lowercase())
        require(envelope.epoch == expectedEpoch)
        require(envelope.rosterHash == expectedRosterHash.lowercase())
        envelope
    }.getOrNull()

    private fun validate(envelope: NostrGroupEpochKeyEnvelope) {
        require(envelope.groupId.matches(HEX_32))
        require(envelope.creatorPubkey.matches(HEX_32))
        require(envelope.recipientPubkey.matches(HEX_32))
        require(envelope.creatorPubkey != envelope.recipientPubkey)
        require(envelope.epoch > 0)
        require(envelope.rosterHash.matches(HEX_32))
        require(envelope.createdAtSeconds > 0)
        val key = Base64.getDecoder().decode(envelope.keyBase64)
        require(key.size == 32) { "Group epoch key must be exactly 256 bits" }
    }
}
