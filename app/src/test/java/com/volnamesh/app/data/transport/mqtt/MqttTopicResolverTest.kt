package com.volnamesh.app.data.transport.mqtt

import com.volnamesh.app.core.crypto.ChannelKeyDerivation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttTopicResolverTest {
    private val resolver = MqttTopicResolver()
    private val channelName = "Rescue Team"
    private val passphrase = "A-long-private-channel-passphrase".toCharArray()

    @Test
    fun openChannelUsesStablePublicTopic() {
        assertEquals("volnamesh/v1/ch/public", resolver.resolveOpenChannel())
    }

    @Test
    fun closedChannelTopicDoesNotExposeChannelNameOrPassword() {
        val key = ChannelKeyDerivation.derive(channelName, passphrase)
        val topic = resolver.resolveClosedChannel(channelName, key)

        assertTrue(topic.startsWith("volnamesh/v1/ch/"))
        assertTrue(topic.substringAfterLast('/').matches(Regex("[a-f0-9]{64}")))
        assertFalse(topic.contains(channelName, ignoreCase = true))
        assertFalse(topic.contains(passphrase.concatToString()))
    }

    @Test
    fun wrongPassphraseCannotDeriveSameClosedTopic() {
        val keyA = ChannelKeyDerivation.derive(channelName, passphrase)
        val keyB = ChannelKeyDerivation.derive(
            channelName,
            "A-different-private-channel-passphrase".toCharArray()
        )

        assertNotEquals(
            resolver.resolveClosedChannel(channelName, keyA),
            resolver.resolveClosedChannel(channelName, keyB)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankChannelName() {
        val key = ChannelKeyDerivation.derive(channelName, passphrase)
        resolver.resolveClosedChannel(" ", key)
    }
}
