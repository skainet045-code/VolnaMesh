package com.volnamesh.app.core.settings

import java.util.UUID

/**
 * Anonymous MQTT identity helpers.
 *
 * MQTT 3.1.1 servers are only required to accept client identifiers up to
 * 23 UTF-8 bytes. Keep the public-broker-compatible ID within that limit.
 */
object MqttIdentityFactory {
    private val nodeIdPattern = Regex("[a-f0-9]{16}")

    fun newClientId(): String =
        "volna_" + UUID.randomUUID().toString().replace("-", "").take(17)

    fun validateSenderId(senderId: String): String {
        require(nodeIdPattern.matches(senderId)) {
            "senderId must be exactly eight bytes encoded as lowercase hex"
        }
        return senderId
    }
}
