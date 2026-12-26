package com.volnamesh.app.data.transport.mqtt

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MqttDirectMessageTopicTest {
    @Test
    fun directMessageTopicUsesSha256OfRecipientHexId() {
        val recipientId = "0123456789abcdef"
        val expectedDigest = MessageDigest.getInstance("SHA-256")
            .digest(recipientId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

        assertEquals(
            "volnamesh/v1/dm/$expectedDigest",
            MqttTopicResolver().resolveDirectMessage(recipientId)
        )
    }

    @Test
    fun differentRecipientsHaveDifferentDirectMessageTopics() {
        val resolver = MqttTopicResolver()
        assertNotEquals(
            resolver.resolveDirectMessage("0123456789abcdef"),
            resolver.resolveDirectMessage("fedcba9876543210")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedRecipientNodeId() {
        MqttTopicResolver().resolveDirectMessage("not-a-node")
    }
}
