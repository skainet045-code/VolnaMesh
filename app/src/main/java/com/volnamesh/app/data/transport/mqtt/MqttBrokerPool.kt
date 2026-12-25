package com.volnamesh.app.data.transport.mqtt

import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

/**
 * Best-effort list of public MQTT-over-TLS endpoints.
 * Public brokers are third-party services and must never be treated as a guaranteed SOS path.
 */
data class MqttBroker(val uri: String) {
    init {
        val parsed = runCatching { URI(uri) }
            .getOrElse { throw IllegalArgumentException("Invalid MQTT broker URI", it) }
        require(parsed.scheme.equals("ssl", ignoreCase = true)) {
            "Only mqtt TLS endpoints using ssl:// are allowed"
        }
        require(!parsed.host.isNullOrBlank()) { "MQTT broker host is required" }
        require(parsed.port in 1..65_535) { "MQTT broker port must be explicit" }
        require(parsed.userInfo == null) { "MQTT broker URI must not embed credentials" }
        require(parsed.query == null && parsed.fragment == null) {
            "MQTT broker URI must not contain query or fragment"
        }
    }
}

class MqttBrokerPool(
    brokers: List<MqttBroker> = DEFAULT_BROKERS
) {
    private val endpoints = brokers.toList()
    private val cursor = AtomicInteger(0)

    init {
        require(endpoints.isNotEmpty()) { "At least one MQTT TLS broker is required" }
        require(endpoints.distinctBy { it.uri }.size == endpoints.size) {
            "MQTT broker list must not contain duplicates"
        }
    }

    /** Returns the next endpoint, rotating after each call. */
    fun next(): MqttBroker {
        val index = cursor.getAndUpdate { current ->
            if (current + 1 >= endpoints.size) 0 else current + 1
        }
        return endpoints[index]
    }

    /** Exponential retry delay: 1, 2, 4, ... seconds, capped at 30 seconds. */
    fun backoffMillis(attempt: Int): Long {
        require(attempt >= 0)
        var delay = INITIAL_BACKOFF_MS
        repeat(attempt.coerceAtMost(MAX_BACKOFF_DOUBLINGS)) {
            delay = minOf(MAX_BACKOFF_MS, delay * 2)
        }
        return delay
    }

    companion object {
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
        private const val MAX_BACKOFF_DOUBLINGS = 8

        val DEFAULT_BROKERS = listOf(
            MqttBroker("ssl://broker.hivemq.com:8883"),
            MqttBroker("ssl://test.mosquitto.org:8886")
        )
    }
}
