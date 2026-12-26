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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional Internet bridge using public TLS MQTT brokers.
 *
 * This transport forwards only already-encoded MeshPacket bytes. End-to-end
 * confidentiality must be applied before send(). Public brokers are shared
 * test infrastructure and do not provide private topics, ACLs or delivery SLA.
 */
class InternetMqttTransport(
    private val clientId: String = newAnonymousMqttClientId(),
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
    private val reconnectSignals = Channel<Unit>(Channel.CONFLATED)
    private val channelTopics = ConcurrentHashMap<Int, String>()

    @Volatile
    private var running = false

    @Volatile
    private var mqttClient: MqttAsyncClient? = null

    @Volatile
    private var nextBrokerIndex = 0

    private var connectionJob: Job? = null

    /** Configure channel topics before start; keys are Mesh channel IDs 1–99. */
    override fun configureChannelTopics(topicsByChannelId: Map<Int, String>) {
        check(!running) { "Channel topics must be configured before MQTT start" }
        require(topicsByChannelId.keys.all { it in 1..99 }) { "Invalid Mesh channel id" }
        require(topicsByChannelId.values.all(::isAllowedTopic)) { "Invalid MQTT topic" }
        channelTopics.clear()
        channelTopics.putAll(topicsByChannelId)
    }

    override suspend fun start() {
        if (running) return
        running = true
        mutableState.value = TransportStatus.CONNECTING
        connectionJob = scope.launch { connectionLoop() }
    }

    override suspend fun stop() {
        running = false
        connectionJob?.cancelAndJoin()
        connectionJob = null
        closeCurrentClient()
        while (reconnectSignals.tryReceive().isSuccess) Unit
        mutableState.value = TransportStatus.STOPPED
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
                setQos(MESSAGE_QOS)
                isRetained = false
            }
            // Queue the MQTT publish asynchronously; do not stall live PTT frames
            // while waiting for a remote QoS acknowledgement.
            client.publish(topic, message)
            true
        }.getOrDefault(false)
    }

    private suspend fun connectionLoop() {
        var backoffMs = INITIAL_BACKOFF_MS
        while (running) {
            while (reconnectSignals.tryReceive().isSuccess) Unit
            mutableState.value = TransportStatus.CONNECTING

            if (connectUsingBrokerPool()) {
                mutableState.value = TransportStatus.CONNECTED
                backoffMs = INITIAL_BACKOFF_MS
                reconnectSignals.receive()
                closeCurrentClient()
                if (running) mutableState.value = TransportStatus.DEGRADED
            } else {
                mutableState.value = TransportStatus.DEGRADED
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    private suspend fun connectUsingBrokerPool(): Boolean {
        val startIndex = nextBrokerIndex
        val ordered = brokerPool.failoverOrder(startIndex)

        ordered.forEachIndexed { offset, endpoint ->
            if (!running) return false
            val endpointIndex = (startIndex + offset) % brokerPool.brokers.size
            val candidate = MqttAsyncClient(endpoint.serverUri, clientId, MemoryPersistence())
            candidate.setCallback(createCallback())

            try {
                withContext(dispatcher) {
                    candidate.connect(createConnectOptions()).waitForCompletion(CONNECT_TIMEOUT_MS)
                    channelTopics.values.distinct().forEach { topic ->
                        candidate.subscribe(topic, MESSAGE_QOS).waitForCompletion(SUBSCRIBE_TIMEOUT_MS)
                    }
                }

                if (!running || !candidate.isConnected) {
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
                    runCatching { candidate.disconnectForcibly(0L, 500L) }
                    runCatching { candidate.close() }
                }
            }
        }

        nextBrokerIndex = (startIndex + 1) % brokerPool.brokers.size
        return false
    }

    private suspend fun closeCurrentClient() {
        val client = mqttClient
        mqttClient = null
        if (client == null) return

        withContext(dispatcher) {
            runCatching {
                if (client.isConnected) {
                    client.disconnect(0L).waitForCompletion(DISCONNECT_TIMEOUT_MS)
                }
            }
            runCatching { client.close() }
        }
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
            reconnectSignals.trySend(Unit)
        }

        override fun messageArrived(topic: String?, message: MqttMessage?) {
            if (topic == null || topic !in channelTopics.values) return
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
        private const val DISCONNECT_TIMEOUT_MS = 1_000L
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 30_000L
    }
}


/** 23-character anonymous MQTT identifier; no phone number or account data. */
private fun newAnonymousMqttClientId(): String =
    "volna_" + UUID.randomUUID().toString().replace("-", "").take(17)
