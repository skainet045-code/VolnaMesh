package com.volnamesh.app.data.transport.mqtt

import org.junit.Assert.*
import org.junit.Test

class MqttBrokerPoolTest {
    @Test
    fun rotatesBetweenTlsBrokersWithoutRepeatingUntilAllHaveBeenTried() {
        val brokers = listOf(
            MqttBroker("ssl://broker-one.example:8883"),
            MqttBroker("ssl://broker-two.example:8886")
        )
        val pool = MqttBrokerPool(brokers)

        assertEquals(brokers[0], pool.next())
        assertEquals(brokers[1], pool.next())
        assertEquals(brokers[0], pool.next())
    }

    @Test
    fun rejectsNonTlsOrInvalidBrokerUris() {
        assertThrows(IllegalArgumentException::class.java) {
            MqttBrokerPool(listOf(MqttBroker("tcp://broker.example:1883")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MqttBrokerPool(emptyList())
        }
    }

    @Test
    fun retryBackoffDoublesAndIsCapped() {
        val pool = MqttBrokerPool()
        assertEquals(1_000L, pool.backoffMillis(0))
        assertEquals(2_000L, pool.backoffMillis(1))
        assertEquals(4_000L, pool.backoffMillis(2))
        assertEquals(30_000L, pool.backoffMillis(10))
    }
}
