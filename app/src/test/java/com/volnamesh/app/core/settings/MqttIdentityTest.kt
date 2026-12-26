package com.volnamesh.app.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttIdentityTest {
    @Test
    fun clientIdUsesVolnaPrefixAndFullRandomUuid() {
        val clientId = MqttIdentityFactory.newClientId()

        assertTrue(
            "Expected volna_<full UUID>, got $clientId",
            clientId.matches(
                Regex("volna_[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
            )
        )
        assertEquals(42, clientId.length)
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
