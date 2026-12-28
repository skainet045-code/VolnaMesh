package com.volnamesh.app.core.nostr

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class NostrRumorCodecTest {
    private val pubkey = "11".repeat(32)
    private val tags = listOf(listOf("p", "22".repeat(32)), listOf("subject", "hello"))
    private val createdAt = 1_700_000_000L
    private val kind = 14
    private val content = "hello from a NIP-59 rumor"

    @Test
    fun parsesUnsignedRumorWithCanonicalNip01Id() {
        val parsed = NostrRumorCodec.parse(rumorJson())

        assertNotNull(parsed)
        assertEquals(canonicalId(), parsed?.id)
        assertEquals(pubkey, parsed?.pubkey)
        assertEquals(createdAt, parsed?.createdAtSeconds)
        assertEquals(kind, parsed?.kind)
        assertEquals(tags, parsed?.tags)
        assertEquals(content, parsed?.content)
    }

    @Test
    fun rejectsRumorWhenCanonicalContentDoesNotMatchId() {
        val tampered = JSONObject(rumorJson()).put("content", "changed").toString()

        assertNull(NostrRumorCodec.parse(tampered))
    }

    @Test
    fun rejectsSignedRumor() {
        val signed = JSONObject(rumorJson()).put("sig", "00".repeat(64)).toString()

        assertNull(NostrRumorCodec.parse(signed))
    }

    @Test
    fun rejectsMalformedKeysTimestampKindAndTags() {
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("pubkey", "abcd").toString()))
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("created_at", -1).toString()))
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("kind", 65_536).toString()))
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("tags", "not-an-array").toString()))
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("id", canonicalId().uppercase()).toString()))
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("created_at", 1_700_000_000.5).toString()))
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("kind", 14.5).toString()))
        assertNull(NostrRumorCodec.parse(JSONObject(rumorJson()).put("content", 123).toString()))
    }

    @Test
    fun rejectsOversizedAndEmptyInput() {
        assertNull(NostrRumorCodec.parse(""))
        assertNull(NostrRumorCodec.parse(" ".repeat(1_048_577)))
    }

    private fun rumorJson(): String = JSONObject()
        .put("id", canonicalId())
        .put("pubkey", pubkey)
        .put("created_at", createdAt)
        .put("kind", kind)
        .put("tags", tags.toJson())
        .put("content", content)
        .toString()

    private fun canonicalId(): String {
        val canonical = JSONArray()
            .put(0)
            .put(pubkey)
            .put(createdAt)
            .put(kind)
            .put(tags.toJson())
            .put(content)
            .toString()
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun List<List<String>>.toJson(): JSONArray =
        JSONArray().also { outer ->
            forEach { tag -> outer.put(JSONArray().also { inner -> tag.forEach(inner::put) }) }
        }
}
