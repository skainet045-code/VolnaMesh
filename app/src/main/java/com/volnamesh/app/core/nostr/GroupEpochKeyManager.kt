package com.volnamesh.app.core.nostr

import com.volnamesh.app.data.messenger.MessengerEventDao
import com.volnamesh.app.data.messenger.MessengerGroupEpochKeyEntity
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Creates and retrieves group epoch keys.
 *
 * Raw AES key bytes exist only in memory. Room stores the ciphertext produced by
 * LocalHistoryCipher, backed in production by Android Keystore AES-GCM.
 */
@Singleton
class GroupEpochKeyManager @Inject constructor(
    private val identityStore: LocalHistoryCipher,
    private val eventDao: MessengerEventDao
) {
    private val random = SecureRandom()

    /**
     * Returns the existing key for this exact epoch or atomically persists a new one.
     * A duplicate epoch with a different roster digest is treated as a security error.
     */
    suspend fun createOrLoad(
        groupId: String,
        epoch: Long,
        rosterHash: String,
        nowMillis: Long = System.currentTimeMillis()
    ): ByteArray {
        require(groupId.matches(HEX_32)) { "Group ID must be 32-byte lowercase hex" }
        require(rosterHash.matches(HEX_32)) { "Roster digest must be 32-byte lowercase hex" }
        require(epoch > 0) { "Group epoch must be positive" }
        require(nowMillis > 0) { "Creation time must be positive" }

        val existing = eventDao.findGroupEpochKey(groupId, epoch)
        if (existing != null) return decryptAndValidate(existing, rosterHash)

        val rawKey = ByteArray(KEY_BYTES).also(random::nextBytes)
        val encoded = Base64.getEncoder().encodeToString(rawKey)
        val encryptedAtRest = identityStore.encryptLocalHistory(encoded)
        val candidate = MessengerGroupEpochKeyEntity(
            groupId = groupId,
            epoch = epoch,
            rosterHash = rosterHash,
            encryptedKey = encryptedAtRest,
            createdAtMillis = nowMillis
        )

        val inserted = eventDao.insertGroupEpochKey(candidate)
        if (inserted != -1L) return rawKey

        // Another coroutine may have won the (groupId, epoch) primary-key race.
        val winner = eventDao.findGroupEpochKey(groupId, epoch)
            ?: error("Group epoch key insert conflicted but no stored key was found")
        return decryptAndValidate(winner, rosterHash)
    }

    suspend fun importBundle(bundle: NostrGroupEpochKeyBundle, localPubkey: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        require(localPubkey.matches(HEX_32) && nowMillis > 0)
        val roster = bundle.roster
        val envelope = bundle.epochKey
        require(envelope.recipientPubkey == localPubkey && envelope.creatorPubkey == roster.creatorPubkey)
        require(envelope.groupId == roster.groupId && envelope.epoch == roster.revision)
        require(envelope.rosterHash == NostrGroupRosterDigest.compute(roster))
        if (roster.members.none { it.pubkey == localPubkey }) return false
        val group = eventDao.findGroup(roster.groupId) ?: return false
        if (!group.localMembershipActive || group.creatorPubkey != roster.creatorPubkey || group.title != roster.title || group.membershipRevision != roster.revision) return false
        val members = eventDao.getGroupMembers(roster.groupId)
        val localSnapshot = NostrGroupRosterSnapshot(group.groupId, group.title, group.creatorPubkey, group.membershipRevision, members.map { NostrGroupRosterMember(it.pubkey, it.role) })
        if (NostrGroupRosterDigest.compute(localSnapshot) != envelope.rosterHash) return false
        val incoming = Base64.getDecoder().decode(envelope.keyBase64)
        try {
            require(incoming.size == KEY_BYTES) { "Imported group epoch key must be 256 bits" }
            val existing = eventDao.findGroupEpochKey(roster.groupId, roster.revision)
            if (existing != null) {
                if (existing.rosterHash != envelope.rosterHash) return false
                val stored = runCatching { decryptAndValidate(existing, envelope.rosterHash) }.getOrNull() ?: return false
                return try { java.security.MessageDigest.isEqual(stored, incoming) } finally { stored.fill(0) }
            }
            val candidate = MessengerGroupEpochKeyEntity(roster.groupId, roster.revision, envelope.rosterHash, identityStore.encryptLocalHistory(envelope.keyBase64), nowMillis)
            if (eventDao.insertGroupEpochKey(candidate) != -1L) return true
            val winner = eventDao.findGroupEpochKey(roster.groupId, roster.revision) ?: return false
            if (winner.rosterHash != envelope.rosterHash) return false
            val stored = runCatching { decryptAndValidate(winner, envelope.rosterHash) }.getOrNull() ?: return false
            return try { java.security.MessageDigest.isEqual(stored, incoming) } finally { stored.fill(0) }
        } finally { incoming.fill(0) }
    }
    /** Returns null when this device has no key for the requested epoch. */
    suspend fun load(groupId: String, epoch: Long, expectedRosterHash: String): ByteArray? {
        require(groupId.matches(HEX_32))
        require(epoch > 0)
        require(expectedRosterHash.matches(HEX_32))
        val stored = eventDao.findGroupEpochKey(groupId, epoch) ?: return null
        return decryptAndValidate(stored, expectedRosterHash)
    }

    /** Returns locally available epochs newest first, without exposing key material. */
    suspend fun availableEpochs(groupId: String): List<Long> {
        require(groupId.matches(HEX_32))
        return eventDao.getGroupEpochKeys(groupId).map { it.epoch }
    }

    private fun decryptAndValidate(
        stored: MessengerGroupEpochKeyEntity,
        expectedRosterHash: String
    ): ByteArray {
        require(stored.rosterHash == expectedRosterHash) {
            "Stored group key belongs to a different roster revision"
        }
        val encoded = identityStore.decryptLocalHistory(stored.encryptedKey)
        val raw = Base64.getDecoder().decode(encoded)
        require(raw.size == KEY_BYTES) { "Stored group epoch key is not 256 bits" }
        return raw
    }

    private companion object {
        const val KEY_BYTES = 32
        val HEX_32 = Regex("[0-9a-f]{64}")
    }
}
