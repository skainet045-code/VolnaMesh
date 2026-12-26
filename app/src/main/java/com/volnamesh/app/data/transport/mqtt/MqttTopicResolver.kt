package com.volnamesh.app.data.transport.mqtt

import com.volnamesh.app.core.crypto.ChannelKeyDerivation
import javax.crypto.SecretKey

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

    companion object {
        const val PUBLIC_TOPIC = "volnamesh/v1/ch/public"
        const val PRIVATE_TOPIC_PREFIX = "volnamesh/v1/ch/"
    }
}
