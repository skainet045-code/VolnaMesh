package com.volnamesh.app.core.nostr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.json.JSONObject

class NostrProfileMetadataTest {
    @Test
    fun encodesNicknameAsPublicNip01Profile() {
        val content = JSONObject(NostrProfileMetadata.encode("Волна_7", "  Привет!  "))

        assertEquals("Волна_7", content.getString("name"))
        assertEquals("Волна_7", content.getString("display_name"))
        assertEquals("Привет!", content.getString("about"))
    }

    @Test
    fun rejectsInvalidNickname() {
        assertThrows(IllegalArgumentException::class.java) {
            NostrProfileMetadata.encode("x")
        }
    }

    @Test
    fun rejectsOversizedDescription() {
        assertThrows(IllegalArgumentException::class.java) {
            NostrProfileMetadata.encode("Volna", "a".repeat(NostrProfileMetadata.MAX_ABOUT_LENGTH + 1))
        }
    }

    @Test
    fun trimsNicknameAndDescription() {
        val content = JSONObject(NostrProfileMetadata.encode("  Volna_7  ", "  Hello  "))
        assertEquals("Volna_7", content.getString("name"))
        assertEquals("Hello", content.getString("about"))
    }
}
