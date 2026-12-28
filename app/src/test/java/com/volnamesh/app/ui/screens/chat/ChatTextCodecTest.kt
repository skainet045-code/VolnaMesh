package com.volnamesh.app.ui.screens.chat

import java.nio.charset.CharacterCodingException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets

class ChatTextCodecTest {
    @Test
    fun roundTripsCyrillicEmojiAndPunctuation() {
        val text = "ВолнаMesh — связь работает! 📡🔒"
        assertEquals(text, ChatTextCodec.decode(ChatTextCodec.encode(text)))
    }

    @Test
    fun rejectsMalformedUtf8InsteadOfReplacingBytes() {
        val malformed = byteArrayOf(0xC3.toByte(), 0x28)
        assertRejected { ChatTextCodec.decode(malformed) }
    }

    @Test
    fun rejectsEmptyAndWhitespaceOnlyMessages() {
        assertRejected { ChatTextCodec.encode("") }
        assertRejected { ChatTextCodec.encode("   ") }
        assertRejected { ChatTextCodec.decode(byteArrayOf()) }
        assertRejected { ChatTextCodec.decode("   ".toByteArray(StandardCharsets.UTF_8)) }
    }

    @Test
    fun rejectsMessagesLongerThanProtocolUiLimit() {
        assertRejected { ChatTextCodec.encode("я".repeat(ChatTextCodec.MAX_MESSAGE_CHARS + 1)) }
        assertRejected {
            ChatTextCodec.decode("я".repeat(ChatTextCodec.MAX_MESSAGE_CHARS + 1).toByteArray(StandardCharsets.UTF_8))
        }
    }

    @Test
    fun acceptsMessageAtExactCharacterLimit() {
        val text = "я".repeat(ChatTextCodec.MAX_MESSAGE_CHARS)
        assertArrayEquals(text.toByteArray(StandardCharsets.UTF_8), ChatTextCodec.encode(text))
        assertEquals(text, ChatTextCodec.decode(ChatTextCodec.encode(text)))
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid chat text to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        } catch (_: java.nio.charset.CharacterCodingException) {
            // Expected strict UTF-8 decoding failure.
        }
    }
    @Test
    fun encodeRejectsUnpairedSurrogate() {
        try {
            ChatTextCodec.encode("\uD800")
            fail("Expected malformed UTF-16 input to be rejected")
        } catch (_: CharacterCodingException) {
            // Expected: encoder must not silently replace malformed UTF-16.
        }
    }

}
