package com.volnamesh.app.core.nostr

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Parses and validates the unsigned inner event ("rumor") used by NIP-59.
 *
 * Rumors deliberately have no Schnorr signature; their ID is still the
 * canonical NIP-01 hash of [0, pubkey, created_at, kind, tags, content].
 */
internal object NostrRumorCodec {
    private const val MAX_RUMOR_JSON_CHARS = 1_048_576
    private const val HEX_32_PATTERN = "[0-9a-f]{64}"

    fun parse(jsonText: String): NostrRumor? {
        if (jsonText.length !in 1..MAX_RUMOR_JSON_CHARS) return null
        return runCatching {
            val json = JSONObject(jsonText)
            require(!json.has("sig")) { "NIP-59 rumor must be unsigned" }
            val id = json.getString("id").lowercase()
            val pubkey = json.getString("pubkey").lowercase()
            val createdAt = json.getLong("created_at")
            val kind = json.getInt("kind")
            val content = json.getString("content")
            require(id.matches(Regex(HEX_32_PATTERN)) && pubkey.matches(Regex(HEX_32_PATTERN)))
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
            val canonical = JSONArray()
                .put(0)
                .put(pubkey)
                .put(createdAt)
                .put(kind)
                .put(JSONArray().also { outer ->
                    tags.forEach { tag ->
                        outer.put(JSONArray().also { inner -> tag.forEach(inner::put) })
                    }
                })
                .put(content)
                .toString()
            val computedId = MessageDigest.getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            require(computedId == id) { "Rumor ID does not match canonical content" }
            NostrRumor(id, pubkey, createdAt, kind, tags, content)
        }.getOrNull()
    }
}
