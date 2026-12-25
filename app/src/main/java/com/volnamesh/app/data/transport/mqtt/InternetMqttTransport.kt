package com.volnamesh.app.data.transport.mqtt

import com.volnamesh.app.core.crypto.ChannelKeyMaterial
import com.volnamesh.app.core.crypto.MqttPacketEnvelope
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.transport.MeshTransport
import com.volnamesh.app.domain.mesh.transport.TransportConnectionState
import com.volnamesh.app.domain.mesh.transport.TransportId
import com.volnamesh.app.domain.mesh.transport.TransportStatus
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Anonymous MQTT-over-TLS best-effort transport. The complete MeshPacket is encrypted
 * before it reaches the broker. Public broker metadata (IP, timing and message size)
 * remains visible and the broker is not an authorization boundary.
 */
class InternetMqttTransport(
    channelKeys: Map<Int, ChannelKeyMaterial>,
    private val brokerPool: MqttBrokerPool = MqttBrokerPool(),
    private val clientIdPrefix: String = "volnamesh"
) : MeshTransport {
    override val id: TransportId = TransportId.MQTT

    private val keysByChannel = channelKeys.toMap()
    private val keysByTopic = channelKeys.values.associateBy { it.topic }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val _status = MutableStateFlow(TransportStatus())
    override val status = _status.asStateFlow()
    private val _incoming = MutableSharedFlow<MeshPacket>(extraBufferCapacity = 128)
    override val incoming: Flow<MeshPacket> = _incoming.asSharedFlow()

    @Volatile private var mqttClient: MqttAsyncClient? = null
    @Volatile private var lossSignal: CompletableDeferred<Unit>? = null
    @Volatile private var connectionJob: Job? = null

    init {
        require(keysByChannel.isNotEmpty()) { "At least one MQTT channel key is required" }
        require(keysByChannel.keys.all { it in 1..99 }) { "MQTT channel ids must be 1..99" }
        require(clientIdPrefix.isNotBlank())
    }

    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        _status.value = TransportStatus(TransportConnectionState.STARTING)
        connectionJob = scope.launch { connectionLoop() }
    }

    override suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        connectionJob?.cancel()
        withContext(NonCancellable) {
            disconnectAndClose(mqttClient)
        }
        mqttClient = null
        _status.value = TransportStatus(TransportConnectionState.STOPPED)
    }

    override suspend fun send(packet: MeshPacket): Result<Unit> = runCatching {
        check(running.get()) { "MQTT transport is stopped" }
        val channelKey = keysByChannel[packet.channelId]
            ?: error("No MQTT channel key configured for channel ${packet.channelId}")
        val client = mqttClient
        check(client != null && client.isConnected) { "MQTT broker is not connected" }
        val message = MqttMessage(MqttPacketEnvelope.seal(packet, channelKey)).apply {
            qos = MQTT_QOS
            isRetained = false
        }
        withTimeout(PUBLISH_TIMEOUT_MS) {
            awaitMqttAction { listener ->
                client.publish(channelKey.topic, message, null, listener)
            }
        }
    }

    private suspend fun connectionLoop() {
        var attempt = 0
        while (running.get()) {
            val broker = brokerPool.next()
            var client: MqttAsyncClient? = null
            val lost = CompletableDeferred<Unit>()
            lossSignal = lost
            try {
                _status.value = TransportStatus(TransportConnectionState.CONNECTING)
                client = MqttAsyncClient(
                    broker.uri,
                    "$clientIdPrefix-${UUID.randomUUID()}",
                    MemoryPersistence()
                )
                mqttClient = client
                client.setCallback(createCallback(lost))
                val options = MqttConnectOptions().apply {
                    isCleanSession = true
                    isAutomaticReconnect = false
                    connectionTimeout = CONNECT_TIMEOUT_SECONDS
                    keepAliveInterval = KEEP_ALIVE_SECONDS
                    socketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    isHttpsHostnameVerificationEnabled = true
                }

                withTimeout(CONNECT_TIMEOUT_MS) {
                    awaitMqttAction { listener -> client.connect(options, null, listener) }
                }
                keysByChannel.values.distinctBy { it.topic }.forEach { channelKey ->
                    withTimeout(CONNECT_TIMEOUT_MS) {
                        awaitMqttAction { listener ->
                            client.subscribe(channelKey.topic, MQTT_QOS, null, listener)
                        }
                    }
                }

                attempt = 0
                _status.value = TransportStatus(TransportConnectionState.CONNECTED)
                lost.await()
                if (running.get()) throw IllegalStateException("MQTT connection was lost")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (running.get()) {
                    _status.value = TransportStatus(
                        state = TransportConnectionState.DEGRADED,
                        lastError = error.message ?: error.javaClass.simpleName
                    )
                }
            } finally {
                withContext(NonCancellable) {
                    disconnectAndClose(client)
                }
                if (mqttClient === client) mqttClient = null
                lossSignal = null
            }

            if (running.get()) {
                delay(brokerPool.backoffMillis(attempt))
                attempt = (attempt + 1).coerceAtMost(MAX_RETRY_ATTEMPT)
            }
        }
    }

    private fun createCallback(lost: CompletableDeferred<Unit>) =
        object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                // Initial status is set after all configured topics have been subscribed.
            }

            override fun connectionLost(cause: Throwable?) {
                if (!lost.isCompleted) lost.complete(Unit)
                if (running.get()) {
                    _status.value = TransportStatus(
                        state = TransportConnectionState.DEGRADED,
                        lastError = cause?.message ?: "MQTT connection lost"
                    )
                }
            }

            override fun messageArrived(topic: String?, message: MqttMessage?) {
                if (topic == null || message == null || !running.get()) return
                val key = keysByTopic[topic] ?: return
                runCatching { MqttPacketEnvelope.open(message.payload, key) }
                    .onSuccess { packet ->
                        if (packet.channelId in keysByChannel) _incoming.tryEmit(packet)
                    }
                    .onFailure { error ->
                        _status.value = _status.value.copy(
                            state = TransportConnectionState.DEGRADED,
                            lastError = "Rejected MQTT packet: ${error.message}"
                        )
                    }
            }

            override fun deliveryComplete(token: org.eclipse.paho.client.mqttv3.IMqttDeliveryToken?) = Unit
        }

    private suspend fun disconnectAndClose(client: MqttAsyncClient?) {
        if (client == null) return
        runCatching {
            if (client.isConnected) {
                withTimeout(DISCONNECT_TIMEOUT_MS) {
                    awaitMqttAction { listener -> client.disconnect(null, listener) }
                }
            }
        }
        runCatching { client.close() }
    }

    private suspend fun awaitMqttAction(
        register: (IMqttActionListener) -> Unit
    ) = suspendCancellableCoroutine<Unit> { continuation ->
        register(object : IMqttActionListener {
            override fun onSuccess(asyncActionToken: IMqttToken?) {
                if (continuation.isActive) continuation.resume(Unit)
            }

            override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                if (continuation.isActive) {
                    continuation.resumeWithException(exception ?: IllegalStateException("MQTT action failed"))
                }
            }
        })
    }

    companion object {
        private const val MQTT_QOS = 1
        private const val CONNECT_TIMEOUT_SECONDS = 10
        private const val KEEP_ALIVE_SECONDS = 30
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val PUBLISH_TIMEOUT_MS = 10_000L
        private const val DISCONNECT_TIMEOUT_MS = 3_000L
        private const val MAX_RETRY_ATTEMPT = 8
    }
}
