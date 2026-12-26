package com.volnamesh.app.domain.audio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceNegotiationSessionStoreTest {
    @Test
    fun onlyIntendedPeerCanEnableOpusForCurrentChannelSession() = runBlocking {
        val store = VoiceNegotiationSessionStore()
        val session = store.beginPrivate(3, "0123456789abcdef")
        assertEquals("0123456789abcdef", store.recipientIdFor(3))
        assertEquals(session, store.sessionIdFor(3))
        assertFalse(store.isOpusEnabled(3))

        assertFalse(
            store.acknowledge(
                senderId = "fedcba9876543210",
                channelId = 3,
                sessionId = session,
                expiresAtEpochMillis = System.currentTimeMillis() + 5_000,
                supportsAdpcm = true,
                supportsOpus48Khz = true
            )
        )
        assertFalse(store.isOpusEnabled(3))
        assertTrue(
            store.acknowledge(
                senderId = "0123456789abcdef",
                channelId = 3,
                sessionId = session,
                expiresAtEpochMillis = System.currentTimeMillis() + 5_000,
                supportsAdpcm = true,
                supportsOpus48Khz = true
            )
        )
        assertTrue(store.awaitOpus(3, timeoutMillis = 50))
    }

    @Test
    fun legacyPeerAndWrongSessionStayOnAdpcm() {
        val store = VoiceNegotiationSessionStore()
        val session = store.beginPrivate(4, "0123456789abcdef")
        assertFalse(
            store.acknowledge(
                senderId = "0123456789abcdef",
                channelId = 4,
                sessionId = session + 1,
                expiresAtEpochMillis = System.currentTimeMillis() + 5_000,
                supportsAdpcm = true,
                supportsOpus48Khz = false
            )
        )
        assertTrue(
            store.acknowledge(
                senderId = "0123456789abcdef",
                channelId = 4,
                sessionId = session,
                expiresAtEpochMillis = System.currentTimeMillis() + 5_000,
                supportsAdpcm = true,
                supportsOpus48Khz = false
            )
        )
        assertFalse(store.isOpusEnabled(4))
    }

    @Test
    fun clearRemovesPrivateRecipientAndSession() {
        val store = VoiceNegotiationSessionStore()
        store.beginPrivate(2, "0123456789abcdef")
        store.clear()
        assertFalse(store.isOpusEnabled(2))
        assertEquals(null, store.sessionIdFor(2))
        assertEquals(null, store.recipientIdFor(2))
    }
}
