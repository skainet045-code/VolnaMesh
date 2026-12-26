package com.volnamesh.app.data.transport.mqtt

import com.volnamesh.app.core.crypto.ChannelKeyDerivation
import javax.crypto.SecretKey
import java.security.MessageDigest

/**
 * MQTT routing metadata only. A private topic name is an opaque identifier,
 * not an access-control boundary; packet confidentiality comes from AES-GCM.
 */
class MqttTopicResolver {
    fun resolveOpenChannel(): String = PUBLIC_TOPIC

    fun resolveClosedChannel(channelName: String, channelKey: SecretKey): String {
        val topicId = ChannelKeyDerivation.topicId(channelName, channelKey)
        return "$PRIVATE_TOPIC_PREFIX$topicId"
    }

    /**
     * Stable opaque topic for messages addressed to one 8-byte node identity.
     * This hides the raw recipient ID from casual topic inspection; it is not
     * an authorization mechanism and does not encrypt the packet payload.
     */
    fun resolveDirectMessage(recipientNodeId: String): String {
        require(RECIPIENT_ID_PATTERN.matches(recipientNodeId)) {
            "Recipient node ID must be exactly eight bytes encoded as lowercase hex"
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(recipientNodeId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "$DIRECT_MESSAGE_TOPIC_PREFIX$digest"
    }

    companion object {
        const val PUBLIC_TOPIC = "volnamesh/v1/ch/public"
        const val PRIVATE_TOPIC_PREFIX = "volnamesh/v1/ch/"
        const val DIRECT_MESSAGE_TOPIC_PREFIX = "volnamesh/v1/dm/"
        private val RECIPIENT_ID_PATTERN = Regex("[a-f0-9]{16}")
    }
}
