package com.volnamesh.app.data.transport.mqtt

import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.core.settings.MqttIdentityFactory
import com.volnamesh.app.core.settings.MqttIdentityStore
import com.volnamesh.app.domain.transport.MeshTransport
import com.volnamesh.app.domain.transport.MeshTransportId
import com.volnamesh.app.domain.transport.MeshTransportDiagnostics
import com.volnamesh.app.domain.transport.MeshTransportIncomingAcknowledger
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.UUID
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Optional Internet bridge using public TLS MQTT brokers.
 *
 * This transport forwards only already-encoded MeshPacket bytes. End-to-end
 * confidentiality must be applied before send(). Public brokers are shared
 * test infrastructure and do not provide private topics, ACLs or delivery SLA.
 */
class InternetMqttTransport(
    private val clientId: String = MqttIdentityFactory.newClientId(),
    private val brokerPool: PublicBrokerPool = PublicBrokerPool(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val identityStore: MqttIdentityStore? = null,
    initialNodeId: String? = null
) : MeshTransport, MeshTransportDiagnostics, MeshTransportIncomingAcknowledger {
    init {
        require(clientId.matches(Regex("[A-Za-z0-9_-]{1,23}"))) {
            "MQTT clientId must contain 1–23 safe ASCII characters"
        }
    }

    override val id: MeshTransportId = MeshTransportId.INTERNET_MQTT

    private val mutableState = MutableStateFlow(TransportStatus.STOPPED)
    override val state: StateFlow<TransportStatus> = mutableState

    private val mutableDiagnosticMessage = MutableStateFlow<String?>(null)
    override val diagnosticMessage: StateFlow<String?> = mutableDiagnosticMessage

    private val mutableIncoming = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = INCOMING_CAPACITY
    )
    override val incomingPackets: SharedFlow<ByteArray> = mutableIncoming.asSharedFlow()

    private val topicResolver = MqttTopicResolver()
    @Volatile private var activeClientId: String = clientId
    @Volatile private var localNodeId: String? = initialNodeId

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val reconnectSignals = Channel<Unit>(Channel.CONFLATED)
    private data class PendingIncomingAck(val client: MqttAsyncClient, val messageId: Int, val qos: Int)
    private val pendingIncomingAcks = ConcurrentHashMap<UUID, ConcurrentLinkedQueue<PendingIncomingAck>>()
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
        mutableDiagnosticMessage.value = null
        activeClientId = identityStore?.getOrCreateClientId() ?: clientId
        localNodeId = localNodeId?.let { nodeId ->
            identityStore?.getOrCreateSenderId(nodeId) ?: MqttIdentityFactory.validateSenderId(nodeId)
        }
        running = true
        mutableState.value = TransportStatus.CONNECTING
        connectionJob = scope.launch { connectionLoop() }
    }

    override suspend fun stop() {
        running = false
        connectionJob?.cancelAndJoin()
        connectionJob = null
        closeCurrentClient()
        pendingIncomingAcks.clear()
        while (reconnectSignals.tryReceive().isSuccess) Unit
        mutableState.value = TransportStatus.STOPPED
    }

    override suspend fun send(encodedPacket: ByteArray): Boolean = withContext(dispatcher) {
        if (!running || mutableState.value != TransportStatus.CONNECTED) return@withContext false
        if (encodedPacket.isEmpty() || encodedPacket.size > MAX_PACKET_BYTES) return@withContext false

        val packet = runCatching { MeshPacketCodec.decode(encodedPacket) }.getOrNull()
            ?: return@withContext false
        val topic = if (packet.recipientId == com.volnamesh.app.domain.mesh.MeshPacket.BROADCAST_RECIPIENT) {
            channelTopics[packet.channelId]
        } else {
            runCatching { topicResolver.resolveDirectMessage(packet.recipientId) }.getOrNull()
        } ?: return@withContext false
        val client = mqttClient?.takeIf { it.isConnected } ?: return@withContext false

        runCatching {
            val message = MqttMessage(encodedPacket.copyOf()).apply {
                setQos(MESSAGE_QOS)
                isRetained = false
            }
            // QoS 1 is only broker-level acceptance, not end-to-end peer delivery.
            // Wait for the bounded PUBACK so callers never report success merely because
            // Paho accepted the publish into its local queue.
            client.publish(topic, message).waitForCompletion(PUBLISH_ACK_TIMEOUT_MS)
            true
        }.getOrDefault(false)
    }

    override suspend fun acknowledgeIncoming(packetId: UUID): Boolean = withContext(dispatcher) {
        // Multiple relays may publish the same Mesh packet ID. Keep one Paho token
        // per callback so acknowledging one copy never strands another in-flight copy.
        var pending: PendingIncomingAck? = null
        pendingIncomingAcks.computeIfPresent(packetId) { _, queue ->
            pending = queue.poll()
            if (queue.isEmpty()) null else queue
        }
        val token = pending ?: return@withContext false
        val client = token.client.takeIf { it.isConnected } ?: return@withContext false
        val acknowledged = runCatching {
            client.messageArrivedComplete(token.messageId, token.qos)
            true
        }.getOrDefault(false)
        if (!acknowledged) forceReconnect(client)
        acknowledged
    }

    private fun enqueueIncomingAck(packetId: UUID, pending: PendingIncomingAck) {
        pendingIncomingAcks.compute(packetId) { _, queue ->
            (queue ?: ConcurrentLinkedQueue()).apply { add(pending) }
        }
    }

    private fun removeIncomingAck(packetId: UUID, pending: PendingIncomingAck) {
        pendingIncomingAcks.computeIfPresent(packetId) { _, queue ->
            queue.remove(pending)
            if (queue.isEmpty()) null else queue
        }
    }

    private fun forceReconnect(client: MqttAsyncClient) {
        val isCurrentClient = mqttClient === client
        if (isCurrentClient) mutableState.value = TransportStatus.DEGRADED
        scope.launch(dispatcher) {
            runCatching { client.disconnectForcibly(0L, 500L) }
            if (isCurrentClient && mqttClient === client) reconnectSignals.trySend(Unit)
        }
    }

    private fun acknowledgeImmediately(client: MqttAsyncClient, message: MqttMessage) {
        val acknowledged = runCatching {
            client.messageArrivedComplete(message.id, message.qos)
            true
        }.getOrDefault(false)
        if (!acknowledged) forceReconnect(client)
    }

    private suspend fun connectionLoop() {
        var backoffMs = INITIAL_BACKOFF_MS
        while (running) {
            while (reconnectSignals.tryReceive().isSuccess) Unit
            mutableState.value = TransportStatus.CONNECTING

            val connected = try {
                connectUsingBrokerPool()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableDiagnosticMessage.value = describeConnectionFailure("MQTT-клиент", error)
                    .take(MAX_DIAGNOSTIC_LENGTH)
                false
            }
            if (connected) {
                mutableDiagnosticMessage.value = null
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
        val failures = mutableListOf<String>()

        ordered.forEach { endpoint ->
            if (!running) return false
            val endpointIndex = brokerPool.brokers.indexOf(endpoint)
            var candidate: MqttAsyncClient? = null
            try {
                val newClient = MqttAsyncClient(endpoint.serverUri, activeClientId, MemoryPersistence())
                candidate = newClient
                newClient.setManualAcks(true)
                newClient.setCallback(createCallback(newClient))
                withContext(dispatcher) {
                    newClient.connect(createConnectOptions()).waitForCompletion(CONNECT_TIMEOUT_MS)
                    // Publish the live client before subscribing: a broker can deliver
                    // retained/session packets immediately as SUBSCRIBE completes.
                    mqttClient = newClient
                    subscriptionTopics().forEach { topic ->
                        newClient.subscribe(topic, MESSAGE_QOS).waitForCompletion(SUBSCRIBE_TIMEOUT_MS)
                    }
                }

                val connectedClient = candidate
                if (!running || connectedClient == null || !connectedClient.isConnected) {
                    if (mqttClient === connectedClient) mqttClient = null
                    withContext(dispatcher) { runCatching { connectedClient?.close() } }
                    return false
                }

                mqttClient = connectedClient
                // Reconnect to the same broker first so its persistent QoS 1 session is resumed.
                nextBrokerIndex = endpointIndex
                return true
            } catch (cancelled: CancellationException) {
                if (mqttClient === candidate) mqttClient = null
                pendingIncomingAcks.clear()
                withContext(dispatcher) { runCatching { candidate?.close() } }
                throw cancelled
            } catch (exception: Exception) {
                failures += describeConnectionFailure(endpoint.host, exception)
                if (mqttClient === candidate) mqttClient = null
                pendingIncomingAcks.clear()
                withContext(dispatcher) {
                    runCatching { candidate?.disconnectForcibly(0L, 500L) }
                    runCatching { candidate?.close() }
                }
            }
        }

        mutableDiagnosticMessage.value = failures.distinct().joinToString("; ").take(MAX_DIAGNOSTIC_LENGTH)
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

    private fun describeConnectionFailure(host: String, error: Throwable): String {
        val cause = generateSequence(error) { it.cause }.firstOrNull {
            it is UnknownHostException || it is SocketTimeoutException || it is SSLException
        } ?: error
        val reason = when (cause) {
            is UnknownHostException -> "ошибка DNS (имя брокера не найдено)"
            is SocketTimeoutException -> "тайм-аут TCP/TLS-соединения"
            is SSLException -> "ошибка TLS-сертификата или рукопожатия"
            else -> "ошибка MQTT${(cause as? org.eclipse.paho.client.mqttv3.MqttException)?.let { " (код ${it.reasonCode})" } ?: ""}"
        }
        return "$host: $reason"
    }

    private fun createConnectOptions() = MqttConnectOptions().apply {
        // Keep broker-side QoS 1 deliveries until the Room inbox transaction commits.
        isCleanSession = false
        isAutomaticReconnect = false
        connectionTimeout = 10
        keepAliveInterval = 25
        maxInflight = 32
    }

    private fun createCallback(client: MqttAsyncClient) = object : MqttCallback {
        override fun connectionLost(cause: Throwable?) {
            // Paho may deliver a delayed callback from a client that has already
            // been replaced. It must not clear the new client's pending QoS ACKs
            // or mark the replacement connection as degraded.
            if (!running || mqttClient !== client) return
            pendingIncomingAcks.entries.removeIf { (_, queue) ->
                queue.removeIf { pending -> pending.client === client }
                queue.isEmpty()
            }
            mutableState.value = TransportStatus.DEGRADED
            mutableDiagnosticMessage.value = cause?.let { describeConnectionFailure("активный брокер", it) }
                ?: "Соединение с MQTT-брокером потеряно. Повторяем подключение."
            reconnectSignals.trySend(Unit)
        }

        override fun messageArrived(topic: String?, message: MqttMessage?) {
            val incoming = message ?: return
            // Invalid or out-of-scope frames are deterministically discarded and acked,
            // so a poison message cannot permanently occupy the broker's in-flight window.
            if (topic == null || topic !in subscriptionTopics() ||
                incoming.payload.isEmpty() || incoming.payload.size > MAX_PACKET_BYTES
            ) {
                acknowledgeImmediately(client, incoming)
                return
            }

            val payload = incoming.payload.copyOf()
            val packet = runCatching { MeshPacketCodec.decode(payload) }.getOrNull()
            if (packet == null) {
                // A malformed Mesh envelope is deterministic poison input. Complete
                // its QoS delivery through the same guarded path as other invalid frames;
                // if the broker ACK cannot be sent, reconnect so the session can recover.
                acknowledgeImmediately(client, incoming)
                return
            }

            val pendingAck = PendingIncomingAck(client, incoming.id, incoming.qos)
            enqueueIncomingAck(packet.packetId, pendingAck)
            if (!mutableIncoming.tryEmit(payload)) {
                removeIncomingAck(packet.packetId, pendingAck)
                // Do not ack: a persistent broker session can redeliver this QoS 1 frame.
                // Disconnecting also prevents a full SharedFlow from silently stalling the
                // callback while the broker believes the delivery is complete.
                forceReconnect(client)
            }
        }

        override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
    }

    private fun subscriptionTopics(): Set<String> = buildSet {
        addAll(channelTopics.values)
        localNodeId?.let { add(topicResolver.resolveDirectMessage(it)) }
    }

    private fun isAllowedTopic(topic: String): Boolean =
        (topic.startsWith(MqttTopicResolver.PRIVATE_TOPIC_PREFIX) ||
            topic.startsWith(MqttTopicResolver.DIRECT_MESSAGE_TOPIC_PREFIX)) &&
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
        private const val PUBLISH_ACK_TIMEOUT_MS = 3_000L
        private const val DISCONNECT_TIMEOUT_MS = 1_000L
        private const val MAX_DIAGNOSTIC_LENGTH = 500
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 30_000L
    }
}


/** 23-character anonymous MQTT identifier; no phone number or account data. */
