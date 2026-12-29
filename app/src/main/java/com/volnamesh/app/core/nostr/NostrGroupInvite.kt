package com.volnamesh.app.core.nostr

import org.json.JSONObject
import org.json.JSONArray
import java.util.UUID

/**
 * Versioned group-invitation payload. It is intended to be carried only inside
 * an authenticated NIP-17 direct message, never published as a public event.
 */
data class NostrGroupInvite(
    val inviteId: String = UUID.randomUUID().toString(),
    val groupId: String,
    val title: String,
    val creatorPubkey: String,
    val inviteePubkey: String,
    val createdAtSeconds: Long
)

object NostrGroupInviteCodec {
    private const val PROTOCOL = "volnamesh.group.invite"
    private const val VERSION = 1
    private val HEX_32 = Regex("[0-9a-f]{64}")

    fun encode(invite: NostrGroupInvite): String {
        validate(invite)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("invite_id", invite.inviteId)
            .put("group_id", invite.groupId)
            .put("title", invite.title)
            .put("creator", invite.creatorPubkey)
            .put("invitee", invite.inviteePubkey)
            .put("created_at", invite.createdAtSeconds)
            .toString()
    }

    /**
     * Parses only an invitation addressed to this identity and authored by
     * the authenticated NIP-17 sender. The caller must pass the verified
     * rumor author and local recipient identity.
     */
    fun decode(
        content: String,
        authenticatedSenderPubkey: String,
        localRecipientPubkey: String
    ): NostrGroupInvite? = runCatching {
        require(authenticatedSenderPubkey.matches(HEX_32))
        require(localRecipientPubkey.matches(HEX_32))
        val json = JSONObject(content)
        require(json.getString("protocol") == PROTOCOL)
        require(json.getInt("version") == VERSION)
        val invite = NostrGroupInvite(
            inviteId = json.getString("invite_id"),
            groupId = json.getString("group_id"),
            title = json.getString("title"),
            creatorPubkey = json.getString("creator"),
            inviteePubkey = json.getString("invitee"),
            createdAtSeconds = json.getLong("created_at")
        )
        validate(invite)
        require(invite.creatorPubkey == authenticatedSenderPubkey.lowercase())
        require(invite.inviteePubkey == localRecipientPubkey.lowercase())
        invite
    }.getOrNull()

    private fun validate(invite: NostrGroupInvite) {
        require(runCatching { UUID.fromString(invite.inviteId).toString() == invite.inviteId }.getOrDefault(false)) { "Invalid invitation ID" }
        require(invite.groupId.matches(HEX_32)) { "Invalid group ID" }
        require(invite.creatorPubkey.matches(HEX_32)) { "Invalid group creator key" }
        require(invite.inviteePubkey.matches(HEX_32)) { "Invalid invitee key" }
        require(invite.creatorPubkey != invite.inviteePubkey) { "A group creator cannot invite themselves" }
        require(invite.title.isNotBlank() && invite.title.length <= 48) { "Invalid group title" }
        require(invite.createdAtSeconds > 0) { "Invalid invitation timestamp" }
    }
}


/** Authenticated response to one specific group invitation. */
data class NostrGroupInviteResponse(
    val inviteId: String,
    val groupId: String,
    val creatorPubkey: String,
    val inviteePubkey: String,
    val accepted: Boolean,
    val respondedAtSeconds: Long
)

object NostrGroupInviteResponseCodec {
    private const val PROTOCOL = "volnamesh.group.invite.response"
    private const val VERSION = 1
    private val HEX_32 = Regex("[0-9a-f]{64}")

    fun encode(response: NostrGroupInviteResponse): String {
        validate(response)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("invite_id", response.inviteId)
            .put("group_id", response.groupId)
            .put("creator", response.creatorPubkey)
            .put("invitee", response.inviteePubkey)
            .put("accepted", response.accepted)
            .put("responded_at", response.respondedAtSeconds)
            .toString()
    }

    fun decode(content: String, authenticatedSenderPubkey: String, localRecipientPubkey: String): NostrGroupInviteResponse? =
        runCatching {
            require(authenticatedSenderPubkey.matches(HEX_32))
            require(localRecipientPubkey.matches(HEX_32))
            val json = JSONObject(content)
            require(json.getString("protocol") == PROTOCOL)
            require(json.getInt("version") == VERSION)
            val response = NostrGroupInviteResponse(
                inviteId = json.getString("invite_id"),
                groupId = json.getString("group_id"),
                creatorPubkey = json.getString("creator"),
                inviteePubkey = json.getString("invitee"),
                accepted = json.getBoolean("accepted"),
                respondedAtSeconds = json.getLong("responded_at")
            )
            validate(response)
            require(response.inviteePubkey == authenticatedSenderPubkey.lowercase())
            require(response.creatorPubkey == localRecipientPubkey.lowercase())
            response
        }.getOrNull()

    private fun validate(response: NostrGroupInviteResponse) {
        require(runCatching { UUID.fromString(response.inviteId).toString() == response.inviteId }.getOrDefault(false))
        require(response.groupId.matches(HEX_32))
        require(response.creatorPubkey.matches(HEX_32))
        require(response.inviteePubkey.matches(HEX_32))
        require(response.creatorPubkey != response.inviteePubkey)
        require(response.respondedAtSeconds > 0)
    }
}


/** Creator-authenticated, monotonically versioned membership snapshot. */
data class NostrGroupRosterMember(val pubkey: String, val role: String)

data class NostrGroupRosterSnapshot(
    val groupId: String,
    val title: String,
    val creatorPubkey: String,
    val revision: Long,
    val members: List<NostrGroupRosterMember>
)

object NostrGroupRosterCodec {
    private const val PROTOCOL = "volnamesh.group.roster"
    private const val VERSION = 1
    private const val OWNER = "OWNER"
    private const val MEMBER = "MEMBER"
    private const val MAX_MEMBERS = 100
    private val HEX_32 = Regex("[0-9a-f]{64}")

    fun encode(snapshot: NostrGroupRosterSnapshot): String {
        validate(snapshot)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("group_id", snapshot.groupId)
            .put("title", snapshot.title)
            .put("creator", snapshot.creatorPubkey)
            .put("revision", snapshot.revision)
            .put("members", JSONArray().also { array ->
                snapshot.members.forEach { member ->
                    array.put(JSONObject().put("pubkey", member.pubkey).put("role", member.role))
                }
            })
            .toString()
    }

    fun decode(content: String, authenticatedSenderPubkey: String, localRecipientPubkey: String): NostrGroupRosterSnapshot? =
        runCatching {
            require(authenticatedSenderPubkey.matches(HEX_32))
            require(localRecipientPubkey.matches(HEX_32))
            val json = JSONObject(content)
            require(json.getString("protocol") == PROTOCOL)
            require(json.getInt("version") == VERSION)
            val array = json.getJSONArray("members")
            require(array.length() in 1..MAX_MEMBERS)
            val members = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                NostrGroupRosterMember(item.getString("pubkey"), item.getString("role"))
            }
            val snapshot = NostrGroupRosterSnapshot(
                groupId = json.getString("group_id"),
                title = json.getString("title"),
                creatorPubkey = json.getString("creator"),
                revision = json.getLong("revision"),
                members = members
            )
            validate(snapshot)
            require(snapshot.creatorPubkey == authenticatedSenderPubkey.lowercase())
            require(snapshot.members.any { it.pubkey == localRecipientPubkey.lowercase() })
            snapshot
        }.getOrNull()

    private fun validate(snapshot: NostrGroupRosterSnapshot) {
        require(snapshot.groupId.matches(HEX_32))
        require(snapshot.creatorPubkey.matches(HEX_32))
        require(snapshot.title.isNotBlank() && snapshot.title.length <= 48)
        require(snapshot.revision > 0)
        require(snapshot.members.size in 1..MAX_MEMBERS)
        require(snapshot.members.all { it.pubkey.matches(HEX_32) && it.role in setOf(OWNER, MEMBER) })
        require(snapshot.members.map { it.pubkey }.distinct().size == snapshot.members.size)
        require(snapshot.members.count { it.pubkey == snapshot.creatorPubkey && it.role == OWNER } == 1)
        require(snapshot.members.count { it.role == OWNER } == 1)
    }
}


/** Group text payload carried inside an individually encrypted NIP-17 DM. */
data class NostrGroupTextMessage(
    val messageId: String,
    val groupId: String,
    val senderPubkey: String,
    val membershipRevision: Long,
    val createdAtSeconds: Long,
    val text: String
)

object NostrGroupTextMessageCodec {
    private const val PROTOCOL = "volnamesh.group.message"
    private const val VERSION = 1
    private val HEX_32 = Regex("[0-9a-f]{64}")

    fun encode(message: NostrGroupTextMessage): String {
        validate(message)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("message_id", message.messageId)
            .put("group_id", message.groupId)
            .put("sender", message.senderPubkey)
            .put("membership_revision", message.membershipRevision)
            .put("created_at", message.createdAtSeconds)
            .put("text", message.text)
            .toString()
    }

    fun decode(content: String, authenticatedSenderPubkey: String): NostrGroupTextMessage? =
        runCatching {
            require(authenticatedSenderPubkey.matches(HEX_32))
            val json = JSONObject(content)
            require(json.getString("protocol") == PROTOCOL)
            require(json.getInt("version") == VERSION)
            val message = NostrGroupTextMessage(
                messageId = json.getString("message_id"),
                groupId = json.getString("group_id"),
                senderPubkey = json.getString("sender"),
                membershipRevision = json.getLong("membership_revision"),
                createdAtSeconds = json.getLong("created_at"),
                text = json.getString("text")
            )
            validate(message)
            require(message.senderPubkey == authenticatedSenderPubkey.lowercase())
            message
        }.getOrNull()

    private fun validate(message: NostrGroupTextMessage) {
        require(runCatching { UUID.fromString(message.messageId).toString() == message.messageId }.getOrDefault(false))
        require(message.groupId.matches(HEX_32))
        require(message.senderPubkey.matches(HEX_32))
        require(message.membershipRevision > 0)
        require(message.createdAtSeconds > 0)
        require(message.text.isNotBlank())
        require(message.text.toByteArray(Charsets.UTF_8).size <= 16_384)
    }
}


/** Creator-signed (inside authenticated NIP-17) notice that one local member was removed. */
data class NostrGroupMembershipRevocation(
    val groupId: String,
    val creatorPubkey: String,
    val targetPubkey: String,
    val membershipRevision: Long,
    val revokedAtSeconds: Long
)

object NostrGroupMembershipRevocationCodec {
    private const val PROTOCOL = "volnamesh.group.membership.revocation"
    private const val VERSION = 1
    private val HEX_32 = Regex("[0-9a-f]{64}")

    fun encode(revocation: NostrGroupMembershipRevocation): String {
        validate(revocation)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("group_id", revocation.groupId)
            .put("creator", revocation.creatorPubkey)
            .put("target", revocation.targetPubkey)
            .put("membership_revision", revocation.membershipRevision)
            .put("revoked_at", revocation.revokedAtSeconds)
            .toString()
    }

    fun decode(content: String, authenticatedSenderPubkey: String, localRecipientPubkey: String): NostrGroupMembershipRevocation? =
        runCatching {
            require(authenticatedSenderPubkey.matches(HEX_32) && localRecipientPubkey.matches(HEX_32))
            val json = JSONObject(content)
            require(json.getString("protocol") == PROTOCOL)
            require(json.getInt("version") == VERSION)
            val revocation = NostrGroupMembershipRevocation(
                groupId = json.getString("group_id"),
                creatorPubkey = json.getString("creator"),
                targetPubkey = json.getString("target"),
                membershipRevision = json.getLong("membership_revision"),
                revokedAtSeconds = json.getLong("revoked_at")
            )
            validate(revocation)
            require(revocation.creatorPubkey == authenticatedSenderPubkey.lowercase())
            require(revocation.targetPubkey == localRecipientPubkey.lowercase())
            revocation
        }.getOrNull()

    private fun validate(value: NostrGroupMembershipRevocation) {
        require(value.groupId.matches(HEX_32))
        require(value.creatorPubkey.matches(HEX_32))
        require(value.targetPubkey.matches(HEX_32))
        require(value.creatorPubkey != value.targetPubkey)
        require(value.membershipRevision > 1)
        require(value.revokedAtSeconds > 0)
    }
}
