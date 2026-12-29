package com.volnamesh.app.core.nostr

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class NostrEvent(
    val id: String,
    val pubkey: String,
    val createdAtSeconds: Long,
    val kind: Int,
    val tags: List<List<String>>,
    val content: String,
    val signature: String
)

/** NIP-01 event canonicalization, id hashing, and BIP-340 signature verification. */
object NostrEventCodec {
    private const val MAX_EVENT_JSON_CHARS = 1_048_576

    /** Return the canonical NIP-01 event id for signed events and unsigned rumors. */
    fun eventId(
        pubkeyHex: String,
        createdAtSeconds: Long,
        kind: Int,
        tags: List<List<String>>,
        content: String
    ): String {
        require(pubkeyHex.matches(HEX_32))
        require(createdAtSeconds >= 0L && kind in 0..65_535)
        return sha256(canonicalJson(pubkeyHex.lowercase(), createdAtSeconds, kind, tags, content)
            .toByteArray(Charsets.UTF_8)).toHex()
    }

    fun encodeSigned(
        pubkeyHex: String,
        createdAtSeconds: Long,
        kind: Int,
        tags: List<List<String>>,
        content: String,
        signEventId: (ByteArray) -> ByteArray
    ): String {
        require(pubkeyHex.matches(HEX_32)) { "Nostr public key must be 32-byte hex" }
        require(createdAtSeconds >= 0L) { "Nostr timestamp cannot be negative" }
        require(kind in 0..65_535) { "Nostr event kind is out of range" }
        val canonical = canonicalJson(pubkeyHex, createdAtSeconds, kind, tags, content)
        val idBytes = sha256(canonical.toByteArray(Charsets.UTF_8))
        val signature = signEventId(idBytes)
        require(signature.size == 64) { "Nostr signer must return a 64-byte Schnorr signature" }
        return JSONObject()
            .put("id", idBytes.toHex())
            .put("pubkey", pubkeyHex)
            .put("created_at", createdAtSeconds)
            .put("kind", kind)
            .put("tags", tagsToJson(tags))
            .put("content", content)
            .put("sig", signature.toHex())
            .toString()
    }

    fun parseAndVerify(eventJson: String): NostrEvent? {
        if (eventJson.length !in 1..MAX_EVENT_JSON_CHARS) return null
        return runCatching {
            val json = JSONObject(eventJson)
            val id = json.getString("id").lowercase()
            val pubkey = json.getString("pubkey").lowercase()
            val createdAt = json.getLong("created_at")
            val kind = json.getInt("kind")
            val content = json.getString("content")
            val signature = json.getString("sig").lowercase()
            require(id.matches(HEX_32) && pubkey.matches(HEX_32) && signature.matches(HEX_64))
            require(createdAt >= 0L && kind in 0..65_535)
            val tagsArray = json.getJSONArray("tags")
            val tags = buildList {
                for (i in 0 until tagsArray.length()) {
                    val tag = tagsArray.getJSONArray(i)
                    add(buildList {
                        for (j in 0 until tag.length()) add(tag.getString(j))
                    })
                }
            }
            val canonical = canonicalJson(pubkey, createdAt, kind, tags, content)
            val computedId = sha256(canonical.toByteArray(Charsets.UTF_8))
            require(computedId.toHex() == id) { "Nostr event ID does not match canonical content" }
            require(NostrSchnorr.verify(computedId, signature.hexToBytes(), pubkey.hexToBytes())) {
                "Nostr event signature is invalid"
            }
            NostrEvent(id, pubkey, createdAt, kind, tags, content, signature)
        }.getOrNull()
    }

    private fun canonicalJson(
        pubkey: String,
        createdAtSeconds: Long,
        kind: Int,
        tags: List<List<String>>,
        content: String
    ): String = buildString {
        // NIP-01 hashes the exact JSON.stringify([0, pubkey, created_at, kind, tags, content])
        // representation. Build the array explicitly so org.json number coercion cannot
        // change a Long timestamp into a floating-point representation on Android.
        append("[0,")
        append(quoteJsonString(pubkey))
        append(',')
        append(createdAtSeconds)
        append(',')
        append(kind)
        append(",[")
        append(tags.joinToString(",") { tag ->
            tag.joinToString(",", prefix = "[", postfix = "]", transform = { quoteJsonString(it) })
        })
        append("],")
        append(quoteJsonString(content))
        append(']')
    }

    /** NIP-01 requires the same minimal string escaping as JSON.stringify. */
    private fun quoteJsonString(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\\\"")
                '\\\\' -> append("\\\\\\\\")
                '\\b' -> append("\\\\b")
                '\\u000C' -> append("\\\\f")
                '\\n' -> append("\\\\n")
                '\\r' -> append("\\\\r")
                '\\t' -> append("\\\\t")
                else -> if (character.code < 0x20) {
                    append("\\\\u")
                    append(character.code.toString(16).padStart(4, '0'))
                } else {
                    append(character)
                }
            }
        }
        append('"')
    }

    private fun tagsToJson(tags: List<List<String>>): JSONArray =
        JSONArray().also { outer ->
            tags.forEach { tag ->
                outer.put(JSONArray().also { inner -> tag.forEach(inner::put) })
            }
        }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val HEX_32 = Regex("[0-9a-fA-F]{64}")
    private val HEX_64 = Regex("[0-9a-fA-F]{128}")
}
