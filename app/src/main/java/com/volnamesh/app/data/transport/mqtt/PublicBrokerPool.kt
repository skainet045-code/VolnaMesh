package com.volnamesh.app.data.transport.mqtt

/** Public best-effort MQTT endpoint. TCP is deliberately opt-in and never used by default. */
data class PublicMqttBroker(
    val host: String,
    val port: Int = TLS_PORT,
    val scheme: String = "ssl"
) {
    init {
        require(host.matches(Regex("[A-Za-z0-9.-]{1,253}"))) { "Invalid broker host" }
        require(port in 1..65_535) { "Invalid broker port" }
        require(scheme == "ssl" || scheme == "tcp") { "Unsupported MQTT scheme" }
        require((scheme == "ssl" && port == TLS_PORT) || (scheme == "tcp" && port == TCP_PORT)) {
            "TLS must use 8883 and plaintext TCP must use 1883"
        }
    }

    val serverUri: String
        get() = "$scheme://$host:$port"

    companion object {
        const val TLS_PORT = 8883
        const val TCP_PORT = 1883
    }
}

/**
 * TLS endpoints are always attempted first. The insecure list is appended only
 * when the caller explicitly opts in; never silently downgrade private traffic.
 */
class PublicBrokerPool(
    brokers: List<PublicMqttBroker> = DEFAULT_BROKERS,
    allowInsecureTcpFallback: Boolean = false
) {
    private val endpoints = (brokers + if (allowInsecureTcpFallback) INSECURE_TCP_FALLBACK else emptyList()).toList()

    init {
        require(endpoints.isNotEmpty()) { "At least one broker is required" }
        require(endpoints.distinctBy { it.serverUri }.size == endpoints.size) {
            "Broker endpoints must be unique"
        }
        require(endpoints.take(brokers.size).all { it.scheme == "ssl" }) {
            "TLS brokers must precede optional plaintext fallbacks"
        }
    }

    val brokers: List<PublicMqttBroker>
        get() = endpoints

    private val secureBrokerCount = brokers.size

    fun nextIndex(currentIndex: Int): Int {
        require(currentIndex in -1 until endpoints.size)
        if (currentIndex < 0 || currentIndex >= secureBrokerCount) return 0
        return (currentIndex + 1) % secureBrokerCount
    }

    /** Try every TLS endpoint before considering any explicitly enabled TCP fallback. */
    fun failoverOrder(startIndex: Int = 0): List<PublicMqttBroker> {
        require(startIndex in endpoints.indices)
        val secureStart = if (startIndex >= secureBrokerCount) 0 else startIndex
        val secureOrder = (0 until secureBrokerCount).map { offset ->
            endpoints[(secureStart + offset) % secureBrokerCount]
        }
        return secureOrder + endpoints.drop(secureBrokerCount)
    }

    companion object {
        val DEFAULT_BROKERS = listOf(
            PublicMqttBroker("broker.hivemq.com"),
            PublicMqttBroker("test.mosquitto.org"),
            PublicMqttBroker("broker.emqx.io")
        )
        private val INSECURE_TCP_FALLBACK = listOf(
            PublicMqttBroker("broker.hivemq.com", PublicMqttBroker.TCP_PORT, "tcp"),
            PublicMqttBroker("test.mosquitto.org", PublicMqttBroker.TCP_PORT, "tcp"),
            PublicMqttBroker("broker.emqx.io", PublicMqttBroker.TCP_PORT, "tcp")
        )
    }
}
