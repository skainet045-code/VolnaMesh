package com.volnamesh.app.ui.screens.chat

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Strict UTF-8 boundary for chat payloads. Malformed byte sequences are rejected
 * instead of silently being replaced with U+FFFD by String(byteArray, charset).
 */
internal object ChatTextCodec {
    const val MAX_MESSAGE_CHARS = 4_000

    fun encode(text: String): ByteArray {
        require(text.isNotBlank()) { "Chat message must not be blank" }
        require(text.length <= MAX_MESSAGE_CHARS) { "Chat message is too long" }
        val encoded = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        return ByteArray(encoded.remaining()).also { encoded.get(it) }
    }

    fun decode(bytes: ByteArray): String {
        require(bytes.isNotEmpty()) { "Chat message payload is empty" }
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = decoder.decode(ByteBuffer.wrap(bytes)).toString()
        require(text.isNotBlank()) { "Chat message must not be blank" }
        require(text.length <= MAX_MESSAGE_CHARS) { "Chat message is too long" }
        return text
    }
}
