package com.volnamesh.app.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttIdentityTest {
    @Test
    fun clientIdUsesVolnaPrefixAndMqtt311CompatibleRandomSuffix() {
        val clientId = MqttIdentityFactory.newClientId()

        assertTrue(
            "Expected 23-character anonymous MQTT ID, got $clientId",
            clientId.matches(
                Regex("volna_[0-9a-f]{17}")
            )
        )
        assertEquals(23, clientId.length)
    }

    @Test
    fun senderIdAcceptsExactlyEightBytesAsLowercaseHex() {
        assertEquals(
            "0123456789abcdef",
            MqttIdentityFactory.validateSenderId("0123456789abcdef")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun senderIdRejectsNonHexCharacters() {
        MqttIdentityFactory.validateSenderId("0123456789abcdeg")
    }

    @Test(expected = IllegalArgumentException::class)
    fun senderIdRejectsWrongLength() {
        MqttIdentityFactory.validateSenderId("0123456789abcd")
    }
}
