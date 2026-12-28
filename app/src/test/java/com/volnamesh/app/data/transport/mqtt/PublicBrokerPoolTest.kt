package com.volnamesh.app.data.transport.mqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicBrokerPoolTest {
    @Test
    fun defaultsUseOnlyTlsAndIncludeThreePublicBrokers() {
        val pool = PublicBrokerPool()

        assertEquals(
            listOf(
                "ssl://broker.hivemq.com:8883",
                "ssl://test.mosquitto.org:8883",
                "ssl://broker.emqx.io:8883"
            ),
            pool.brokers.map { it.serverUri }
        )
        assertTrue(pool.brokers.all { it.scheme == "ssl" })
    }

    @Test
    fun failoverOrderRotatesFromSelectedBroker() {
        val pool = PublicBrokerPool()

        assertEquals(
            listOf("broker.emqx.io", "broker.hivemq.com", "test.mosquitto.org"),
            pool.failoverOrder(2).map { it.host }
        )
    }

    @Test
    fun plaintextFallbackIsAvailableOnlyWhenExplicitlyEnabled() {
        val secureOnly = PublicBrokerPool()
        val withFallback = PublicBrokerPool(allowInsecureTcpFallback = true)

        assertTrue(secureOnly.brokers.none { it.scheme == "tcp" })
        assertEquals(3, withFallback.brokers.count { it.scheme == "tcp" })
        assertTrue(withFallback.brokers.take(3).all { it.scheme == "ssl" })
        assertTrue(withFallback.brokers.drop(3).all { it.port == 1883 })
        assertTrue(withFallback.failoverOrder(3).take(3).all { it.scheme == "ssl" })
        assertTrue(withFallback.failoverOrder(3).drop(3).all { it.scheme == "tcp" })
    }
}
