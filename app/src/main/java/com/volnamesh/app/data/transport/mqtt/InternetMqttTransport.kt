package com.volnamesh.app.data.transport.mqtt

import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.transport.MeshTransport
import com.volnamesh.app.domain.transport.MeshTransportId
import com.volnamesh.app.domain.transport.TransportStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional Internet bridge using public TLS MQTT brokers.
 *
 * This transport only forwards already-encoded MeshPacket bytes. End-to-end
 * confidentiality must be applied before send(). Public brokers are shared
 * test infrastructure and do not provide private topics, ACLs or delivery SLA.
 */
class InternetMqttTransport(
    private val clientId: String,
    private val brokerPool: PublicBrokerPool = PublicBrokerPool(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : MeshTransport {
    init {
        require(clientId.matches(Regex("[A-Za-z0-9_-]{1,23}"))) {
            "MQTT clientId must contain 1–23 safe ASCII characters"
        }
    }

    override val id: MeshTransportId = MeshTransportId.INTERNET_MQTT

    private val mutableState = MutableStateFlow(TransportStatus.STOPPED)
    override val state: StateFlow<TransportStatus> = mutableState

    private val mutableIncoming = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = INCOMING_CAPACITY
    )
    override val incomingPackets: SharedFlow<ByteArray> = mutableIncoming.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val lifecycleMutex = Mutex()
    private val reconnectMutex = Mutex()
    private val channelTopics = ConcurrentHashMap<Int, String>()

    @Volatile
    private var running = false

    @Volatile
    private var mqttClient: MqttAsyncClient? = null

    @Volatile
    private var nextBrokerIndex = 0

    private var connectionJob: Job? = null

    /**
     * Registers the topics that correspond to active channel IDs. Configure before start.
     * The packet's channelId is read from the existing MeshPacket envelope at publish time.
     */
    fun configureChannelTopics(topicsByChannelId: Map<Int, String>) {
        check(!running) { "Channel topics must be configured before MQTT start" }
        require(topicsByChannelId.keys.all { it in 1..99 }) { "Invalid Mesh channel id" }
        require(topicsByChannelId.values.all(::isAllowedTopic)) { "Invalid MQTT topic" }
        channelTopics.clear()
        channelTopics.putAll(topicsByChannelId)
    }

    override suspend fun start() {
        lifecycleMutex.withLock {
            if (running) return
            running = true
            mutableState.value = TransportStatus.CONNECTING
            connectionJob = scope.runConnectionLoop()
        }
    }

    override suspend fun stop() {
        lifecycleMutex.withLock {
            running = false
            connectionJob?.cancelAndJoin()
            connectionJob = null
            val client = mqttClient
            mqttClient = null
            if (client != null) {
                withContext(dispatcher) {
                    runCatching {
                        if (client.isConnected) {
                            client.disconnect().waitForCompletion(DISCONNECT_TIMEOUT_MS)
                        }
                    }
                    runCatching { client.close() }
                }
            }
            mutableState.value = TransportStatus.STOPPED
        }
    }

    override suspend fun send(encodedPacket: ByteArray): Boolean = withContext(dispatcher) {
        if (!running || mutableState.value != TransportStatus.CONNECTED) return@withContext false
        if (encodedPacket.isEmpty() || encodedPacket.size > MAX_PACKET_BYTES) return@withContext false

        val packet = runCatching { MeshPacketCodec.decode(encodedPacket) }.getOrNull()
            ?: return@withContext false
        val topic = channelTopics[packet.channelId] ?: return@withContext false
        val client = mqttClient?.takeIf { it.isConnected } ?: return@withContext false

        runCatching {
            val message = MqttMessage(encodedPacket.copyOf()).apply {
                qos = MESSAGE_QOS
                isRetained = false
            }
            client.publish(topic, message).waitForCompletion(PUBLISH_TIMEOUT_MS)
            true
        }.getOrDefault(false)
    }

    private fun CoroutineScope.runConnectionLoop(): Job = launchConnectionLoop()

    private fun launchConnectionLoop(): Job = scope.launch {
        if (!reconnectMutex.tryLock()) return@launch
        try {
            var backoffMs = INITIAL_BACKOFF_MS
            while (running) {
                mutableState.value = TransportStatus.CONNECTING
                val connected = connectUsingBrokerPool()
                if (connected) {
                    mutableState.value = TransportStatus.CONNECTED
                    return@launch
                }

                mutableState.value = TransportStatus.DEGRADED
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        } finally {
            reconnectMutex.unlock()
        }
    }

    private suspend fun connectUsingBrokerPool(): Boolean {
        val order = brokerPool.failoverOrder(nextBrokerIndex)
        order.forEachIndexed { offset, endpoint ->
            if (!running) return false
            val endpointIndex = (nextBrokerIndex + offset) % brokerPool.brokers.size
            val candidate = MqttAsyncClient(endpoint.serverUri, clientId, MemoryPersistence())
            candidate.setCallback(createCallback())

            try {
                withContext(dispatcher) {
                    candidate.connect(createConnectOptions()).waitForCompletion(CONNECT_TIMEOUT_MS)
                    channelTopics.values.distinct().forEach { topic ->
                        candidate.subscribe(topic, MESSAGE_QOS).waitForCompletion(SUBSCRIBE_TIMEOUT_MS)
                    }
                }
                if (!running) {
                    withContext(dispatcher) { runCatching { candidate.close() } }
                    return false
                }
                mqttClient = candidate
                nextBrokerIndex = brokerPool.nextIndex(endpointIndex)
                return true
            } catch (cancelled: CancellationException) {
                withContext(dispatcher) { runCatching { candidate.close() } }
                throw cancelled
            } catch (_: Exception) {
                withContext(dispatcher) {
                    runCatching {
                        if (candidate.isConnected) candidate.disconnectForcibly()
                    }
                    runCatching { candidate.close() }
                }
            }
        }
        nextBrokerIndex = brokerPool.nextIndex(nextBrokerIndex - 1)
        return false
    }

    private fun createConnectOptions() = MqttConnectOptions().apply {
        isCleanSession = true
        isAutomaticReconnect = false
        connectionTimeout = 10
        keepAliveInterval = 25
        maxInflight = 32
    }

    private fun createCallback() = object : MqttCallback {
        override fun connectionLost(cause: Throwable?) {
            if (!running) return
            mutableState.value = TransportStatus.DEGRADED
            mqttClient = null
            launchConnectionLoop()
        }

        override fun messageArrived(topic: String?, message: MqttMessage?) {
            val payload = message?.payload ?: return
            if (payload.isEmpty() || payload.size > MAX_PACKET_BYTES) return
            mutableIncoming.tryEmit(payload.copyOf())
        }

        override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
    }

    private fun isAllowedTopic(topic: String): Boolean =
        topic.startsWith(MqttTopicResolver.PRIVATE_TOPIC_PREFIX) &&
            topic.length <= MAX_TOPIC_LENGTH &&
            !topic.contains("//") &&
            topic.none { it.isWhitespace() || it == '#' || it == '+' }

    companion object {
        private const val INCOMING_CAPACITY = 64
        private const val MAX_PACKET_BYTES = 300 * 1024
        private const val MAX_TOPIC_LENGTH = 128
        private const val MESSAGE_QOS = 1
        private const val CONNECT_TIMEOUT_MS = 12_000L
        private const val SUBSCRIBE_TIMEOUT_MS = 5_000L
        private const val PUBLISH_TIMEOUT_MS = 5_000L
        private const val DISCONNECT_TIMEOUT_MS = 1_000L
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 30_000L
    }
}
