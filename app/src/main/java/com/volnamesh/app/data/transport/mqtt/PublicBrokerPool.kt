package com.volnamesh.app.data.transport.mqtt

/** TLS-only public MQTT endpoints. These are shared best-effort test services. */
data class PublicMqttBroker(
    val host: String,
    val port: Int = TLS_PORT
) {
    init {
        require(host.matches(Regex("[A-Za-z0-9.-]{1,253}"))) { "Invalid broker host" }
        require(port in 1..65_535) { "Invalid broker port" }
    }

    val serverUri: String
        get() = "ssl://$host:$port"

    companion object {
        const val TLS_PORT = 8883
    }
}

/** Ordered failover list; caller applies bounded exponential reconnect backoff. */
class PublicBrokerPool(
    brokers: List<PublicMqttBroker> = DEFAULT_BROKERS
) {
    private val endpoints = brokers.toList()

    init {
        require(endpoints.isNotEmpty()) { "At least one broker is required" }
        require(endpoints.distinctBy { it.serverUri }.size == endpoints.size) {
            "Broker endpoints must be unique"
        }
    }

    val brokers: List<PublicMqttBroker>
        get() = endpoints

    fun nextIndex(currentIndex: Int): Int {
        require(currentIndex in -1 until endpoints.size)
        return (currentIndex + 1) % endpoints.size
    }

    fun failoverOrder(startIndex: Int = 0): List<PublicMqttBroker> {
        require(startIndex in endpoints.indices)
        return endpoints.indices.map { offset ->
            endpoints[(startIndex + offset) % endpoints.size]
        }
    }

    companion object {
        val DEFAULT_BROKERS = listOf(
            PublicMqttBroker("broker.hivemq.com"),
            PublicMqttBroker("test.mosquitto.org")
        )
    }
}
