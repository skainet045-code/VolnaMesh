package com.volnamesh.app.core.nostr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class NostrBech32Test {
    @Test
    fun npubRoundTrips32BytePublicKey() {
        val key = ByteArray(32) { it.toByte() }
        val encoded = NostrBech32.encodeNpub(key)
        assertTruePrefix(encoded, "npub1")
        assertArrayEquals(key, NostrBech32.decodeNpub(encoded))
    }

    @Test
    fun nsecRoundTripsAndUsesPrivatePrefix() {
        val secret = ByteArray(32) { (it + 1).toByte() }
        val encoded = NostrBech32.encodeNsec(secret)
        assertTruePrefix(encoded, "nsec1")
        assertArrayEquals(secret, NostrBech32.decodeNsec(encoded))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWrongKeyPrefix() {
        NostrBech32.decodeNpub(NostrBech32.encodeNsec(ByteArray(32) { 7 }))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCorruptedChecksum() {
        val encoded = NostrBech32.encodeNpub(ByteArray(32) { 3 })
        val last = if (encoded.last() == 'q') 'p' else 'q'
        NostrBech32.decodeNpub(encoded.dropLast(1) + last)
    }

    private fun assertTruePrefix(value: String, prefix: String) {
        assertEquals(true, value.startsWith(prefix))
    }
}
