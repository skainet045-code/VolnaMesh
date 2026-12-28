package com.volnamesh.app.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelKeyDerivationTest {
    @Test
    fun sameChannelAndPassphraseDeriveSameAes256Key() {
        val first = ChannelKeyDerivation.derive("Rescue Team", "A-long-passphrase-2026".toCharArray())
        val second = ChannelKeyDerivation.derive("Rescue Team", "A-long-passphrase-2026".toCharArray())

        assertEquals(32, first.encoded.size)
        assertArrayEquals(first.encoded, second.encoded)
    }

    @Test
    fun differentPassphrasesDeriveDifferentKeysAndTopics() {
        val firstKey = ChannelKeyDerivation.derive("Rescue Team", "A-long-passphrase-2026".toCharArray())
        val secondKey = ChannelKeyDerivation.derive("Rescue Team", "Another-passphrase-2026".toCharArray())

        assertFalse(firstKey.encoded.contentEquals(secondKey.encoded))
        val firstTopic = ChannelKeyDerivation.topicId("Rescue Team", firstKey)
        val secondTopic = ChannelKeyDerivation.topicId("Rescue Team", secondKey)
        assertNotEquals(firstTopic, secondTopic)
        assertTrue(firstTopic.matches(Regex("[a-f0-9]{64}")))
        assertFalse(firstTopic.contains("Rescue"))
    }

    @Test
    fun channelNamesAreNormalizedBeforeDerivation() {
        val first = ChannelKeyDerivation.derive("Rescue Team", "A-long-passphrase-2026".toCharArray())
        val second = ChannelKeyDerivation.derive(" rescue team ", "A-long-passphrase-2026".toCharArray())

        assertArrayEquals(first.encoded, second.encoded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWeakPassphrases() {
        ChannelKeyDerivation.derive("Rescue Team", "weak".toCharArray())
    }
}
