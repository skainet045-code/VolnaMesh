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
            val id = json.get("id") as? String ?: error("Rumor ID must be a string")
            val pubkey = json.get("pubkey") as? String ?: error("Rumor pubkey must be a string")
            val createdAtValue = json.get("created_at")
            val kindValue = json.get("kind")
            require(createdAtValue is Int || createdAtValue is Long) {
                "Rumor timestamp must be an integer"
            }
            require(kindValue is Int || kindValue is Long) {
                "Rumor kind must be an integer"
            }
            val createdAt = (createdAtValue as Number).toLong()
            val kindLong = (kindValue as Number).toLong()
            require(id.matches(Regex(HEX_32_PATTERN)) && pubkey.matches(Regex(HEX_32_PATTERN)))
            require(createdAt >= 0L && kindLong in 0..65_535)
            val kind = kindLong.toInt()
            val content = json.get("content") as? String ?: error("Rumor content must be a string")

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
