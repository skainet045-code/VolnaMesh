package com.volnamesh.app.core.nostr

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * Authenticated AES-256-GCM encryption for group message payloads.
 *
 * The group ID, epoch, and roster digest are authenticated as AAD, so ciphertext
 * cannot be moved between groups or membership epochs. Key distribution and
 * persistence are deliberately handled by separate components.
 */
object NostrGroupMessageCipher {
    private const val PROTOCOL = "volnamesh.group.ciphertext"
    private const val VERSION = 1
    private const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val MAX_PLAINTEXT_BYTES = 16_384
    private val HEX_32 = Regex("[0-9a-f]{64}")
    private val random = SecureRandom()

    data class Context(
        val groupId: String,
        val epoch: Long,
        val rosterHash: String
    )

    /** Reads only authenticated-envelope routing metadata; decrypt() still verifies the GCM tag. */
    fun context(payload: String): Context? = runCatching {
        val json = JSONObject(payload)
        require(json.getString("protocol") == PROTOCOL)
        require(json.getInt("version") == VERSION)
        val groupId = json.getString("group_id")
        val epoch = json.getLong("epoch")
        val rosterHash = json.getString("roster_hash")
        require(groupId.matches(HEX_32) && epoch > 0 && rosterHash.matches(HEX_32))
        Context(groupId, epoch, rosterHash)
    }.getOrNull()

    fun encrypt(
        plaintext: String,
        key: ByteArray,
        groupId: String,
        epoch: Long,
        rosterHash: String
    ): String {
        validateContext(key, groupId, epoch, rosterHash)
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        require(plainBytes.isNotEmpty() && plainBytes.size <= MAX_PLAINTEXT_BYTES) {
            "Group message must contain 1..$MAX_PLAINTEXT_BYTES UTF-8 bytes"
        }
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData(groupId, epoch, rosterHash))
        val encrypted = cipher.doFinal(plainBytes)
        return JSONObject()
            .put("protocol", PROTOCOL)
            .put("version", VERSION)
            .put("group_id", groupId)
            .put("epoch", epoch)
            .put("roster_hash", rosterHash)
            .put("nonce", Base64.getEncoder().encodeToString(nonce))
            .put("ciphertext", Base64.getEncoder().encodeToString(encrypted))
            .toString()
    }

    fun decrypt(
        payload: String,
        key: ByteArray,
        expectedGroupId: String,
        expectedEpoch: Long,
        expectedRosterHash: String
    ): String {
        validateContext(key, expectedGroupId, expectedEpoch, expectedRosterHash)
        val json = JSONObject(payload)
        require(json.getString("protocol") == PROTOCOL) { "Unsupported group ciphertext protocol" }
        require(json.getInt("version") == VERSION) { "Unsupported group ciphertext version" }
        val groupId = json.getString("group_id")
        val epoch = json.getLong("epoch")
        val rosterHash = json.getString("roster_hash")
        require(groupId == expectedGroupId && epoch == expectedEpoch && rosterHash == expectedRosterHash) {
            "Group ciphertext belongs to a different group or roster epoch"
        }
        val nonce = Base64.getDecoder().decode(json.getString("nonce"))
        require(nonce.size == NONCE_BYTES) { "Invalid AES-GCM nonce" }
        val encrypted = Base64.getDecoder().decode(json.getString("ciphertext"))
        require(encrypted.size in (TAG_BITS / 8 + 1)..(MAX_PLAINTEXT_BYTES + TAG_BITS / 8)) {
            "Invalid group ciphertext length"
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData(groupId, epoch, rosterHash))
        val plaintext = cipher.doFinal(encrypted)
        require(plaintext.size in 1..MAX_PLAINTEXT_BYTES) { "Invalid group plaintext length" }
        return plaintext.toString(Charsets.UTF_8)
    }

    private fun validateContext(key: ByteArray, groupId: String, epoch: Long, rosterHash: String) {
        require(key.size == KEY_BYTES) { "Group epoch key must be exactly 256 bits" }
        require(groupId.matches(HEX_32)) { "Group ID must be 32-byte lowercase hex" }
        require(epoch > 0) { "Group epoch must be positive" }
        require(rosterHash.matches(HEX_32)) { "Roster digest must be 32-byte lowercase hex" }
    }

    private fun associatedData(groupId: String, epoch: Long, rosterHash: String): ByteArray =
        "$PROTOCOL\u0000$VERSION\u0000$groupId\u0000$epoch\u0000$rosterHash".toByteArray(Charsets.UTF_8)
}
