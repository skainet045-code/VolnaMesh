package com.volnamesh.app.core.nostr

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NostrPublicProfileCodecTest {
    @Test
    fun decodesVerifiedPublicProfileAndDerivesNpub() {
        val pubkey = "ab".repeat(32)
        val event = NostrEvent(
            id = "cd".repeat(32),
            pubkey = pubkey,
            createdAtSeconds = 123L,
            kind = 0,
            tags = emptyList(),
            content = JSONObject()
                .put("name", "Volna_7")
                .put("display_name", "Волна")
                .put("about", "  Привет  ")
                .toString(),
            signature = "00".repeat(64)
        )

        val profile = NostrPublicProfileCodec.fromVerifiedEvent(event)

        assertEquals("Волна", profile?.nickname)
        assertEquals("Привет", profile?.about)
        assertEquals(pubkey, profile?.pubkeyHex)
        assertEquals(NostrBech32.encodeNpub(ByteArray(32) { 0xab.toByte() }), profile?.npub)
        assertEquals(event.id, profile?.eventId)
    }

    @Test
    fun fallsBackToNameWhenDisplayNameIsMissing() {
        val event = profileEvent(content = """{"name":"Volna_7"}""")
        assertEquals("Volna_7", NostrPublicProfileCodec.fromVerifiedEvent(event)?.nickname)
    }

    @Test
    fun rejectsWrongKindAndMalformedOrEmptyMetadata() {
        assertNull(NostrPublicProfileCodec.fromVerifiedEvent(profileEvent(kind = 1)))
        assertNull(NostrPublicProfileCodec.fromVerifiedEvent(profileEvent(content = "not-json")))
        assertNull(NostrPublicProfileCodec.fromVerifiedEvent(profileEvent(content = """{"about":"hello"}""")))
    }

    private fun profileEvent(
        kind: Int = 0,
        content: String = """{"display_name":"Volna"}"""
    ) = NostrEvent(
        id = "cd".repeat(32),
        pubkey = "ab".repeat(32),
        createdAtSeconds = 123L,
        kind = kind,
        tags = emptyList(),
        content = content,
        signature = "00".repeat(64)
    )
}
