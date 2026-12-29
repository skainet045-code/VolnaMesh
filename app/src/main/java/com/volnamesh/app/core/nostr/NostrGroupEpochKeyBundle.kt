package com.volnamesh.app.core.nostr

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import org.json.JSONObject

/** Canonical roster digest shared by all members for one exact membership revision. */
object NostrGroupRosterDigest {
    fun compute(snapshot: NostrGroupRosterSnapshot): String {
        // Reuse the roster codec's validation before hashing any caller-controlled fields.
        NostrGroupRosterCodec.encode(snapshot)
        // Length-prefix every string and encode the revision as a fixed-width long.
        // This avoids delimiter/newline ambiguity in user-controlled group titles.
        val canonical = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeString(snapshot.groupId)
                output.writeString(snapshot.title)
                output.writeString(snapshot.creatorPubkey)
                output.writeLong(snapshot.revision)
                val members = snapshot.members.sortedBy { it.pubkey }
                output.writeInt(members.size)
                members.forEach { member ->
                    output.writeString(member.pubkey)
                    output.writeString(member.role)
                }
            }
        }.toByteArray()
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical)
            .joinToString("") { "%02x".format(it) }
    }
}

data class NostrGroupEpochKeyBundle(
    val roster: NostrGroupRosterSnapshot,
    val epochKey: NostrGroupEpochKeyEnvelope
)

/**
 * Carries the creator-authenticated roster and recipient-specific epoch key in one
 * NIP-17 DM. This avoids a delivery-order race between separate roster and key DMs.
 */
object NostrGroupEpochKeyBundleCodec {
    private const val PROTOCOL = "volnamesh.group.epoch-key-bundle"
    private const val VERSION = 1

    fun encode(bundle: NostrGroupEpochKeyBundle): String {
        validate(bundle)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("roster", JSONObject(NostrGroupRosterCodec.encode(bundle.roster)))
            .put("epoch_key", JSONObject(NostrGroupEpochKeyCodec.encode(bundle.epochKey)))
            .toString()
    }

    fun decode(
        content: String,
        authenticatedSenderPubkey: String,
        localRecipientPubkey: String
    ): NostrGroupEpochKeyBundle? = runCatching {
        val json = JSONObject(content)
        require(json.getString("protocol") == PROTOCOL)
        require(json.getInt("version") == VERSION)
        val roster = NostrGroupRosterCodec.decode(
            json.getJSONObject("roster").toString(),
            authenticatedSenderPubkey,
            localRecipientPubkey
        ) ?: error("Invalid or unauthenticated group roster")
        val rosterHash = NostrGroupRosterDigest.compute(roster)
        val epochKeyJson = json.getJSONObject("epoch_key").toString()
        val keyFields = JSONObject(epochKeyJson)
        val epochKey = NostrGroupEpochKeyCodec.decode(
            content = epochKeyJson,
            authenticatedSenderPubkey = authenticatedSenderPubkey,
            localRecipientPubkey = localRecipientPubkey,
            expectedGroupId = roster.groupId,
            expectedEpoch = roster.revision,
            expectedRosterHash = rosterHash
        ) ?: error("Invalid or mismatched group epoch key")
        require(keyFields.getString("recipient") == localRecipientPubkey.lowercase())
        NostrGroupEpochKeyBundle(roster, epochKey).also(::validate)
    }.getOrNull()

    private fun validate(bundle: NostrGroupEpochKeyBundle) {
        val roster = bundle.roster
        val key = bundle.epochKey
        require(key.groupId == roster.groupId)
        require(key.creatorPubkey == roster.creatorPubkey)
        require(key.epoch == roster.revision)
        require(roster.members.any { it.pubkey == key.recipientPubkey })
        require(key.rosterHash == NostrGroupRosterDigest.compute(roster))
    }
}

private fun DataOutputStream.writeString(value: String) {
    val encoded = value.toByteArray(Charsets.UTF_8)
    writeInt(encoded.size)
    write(encoded)
}
