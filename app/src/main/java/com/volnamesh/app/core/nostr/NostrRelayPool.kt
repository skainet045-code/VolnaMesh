package com.volnamesh.app.core.nostr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

enum class NostrConnectionStatus { SEARCHING, CONNECTED }

data class NostrRelayConnection(
    val url: String,
    val connected: Boolean,
    val handshakeLatencyMillis: Long? = null
)

data class NostrRelayMessage(val relayUrl: String, val payload: String)
data class NostrRelayAck(val relayUrl: String, val eventId: String, val accepted: Boolean, val message: String)

/**
 * Maintains parallel best-effort WebSocket connections to the built-in relay
 * pool. This class deliberately does not send Mesh packets or PTT traffic.
 */
@Singleton
class NostrRelayPool @Inject constructor() {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val attempts = ConcurrentHashMap<String, Long>()
    private val retryDelays = ConcurrentHashMap<String, Long>()
    private val subscriptions = ConcurrentHashMap<String, String>()
    private val mutableIncoming = MutableSharedFlow<NostrRelayMessage>(extraBufferCapacity = 128)
    val incomingMessages: SharedFlow<NostrRelayMessage> = mutableIncoming.asSharedFlow()
    private val mutableAcknowledgements = MutableSharedFlow<NostrRelayAck>(replay = 32, extraBufferCapacity = 256)
    val acknowledgements: SharedFlow<NostrRelayAck> = mutableAcknowledgements.asSharedFlow()
    private val mutableConnections = MutableStateFlow(
        DefaultNetworkConfig.nostrRelays.map { NostrRelayConnection(it, false) }
    )
    val connections: StateFlow<List<NostrRelayConnection>> = mutableConnections.asStateFlow()
    private val mutableStatus = MutableStateFlow(NostrConnectionStatus.SEARCHING)
    val status: StateFlow<NostrConnectionStatus> = mutableStatus.asStateFlow()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        // Launch every endpoint independently so one slow relay cannot block others.
        DefaultNetworkConfig.nostrRelays.forEach(::connect)
    }

    /** Publish a NIP-01 EVENT to every currently connected relay. */
    fun publishEvent(eventJson: String): Int {
        val event = runCatching { JSONObject(eventJson) }.getOrNull() ?: return 0
        val frame = JSONArray().put("EVENT").put(event).toString()
        return sockets.values.count { it.send(frame) }
    }

    /** Register a NIP-01 REQ and replay it automatically after reconnects. */
    fun subscribe(subscriptionId: String, filterJson: String): Int {
        require(subscriptionId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid Nostr subscription ID" }
        val filter = JSONObject(filterJson)
        subscriptions[subscriptionId] = filter.toString()
        val frame = JSONArray().put("REQ").put(subscriptionId).put(filter).toString()
        return sockets.values.count { it.send(frame) }
    }

    fun closeSubscription(subscriptionId: String): Int {
        subscriptions.remove(subscriptionId)
        val frame = JSONArray().put("CLOSE").put(subscriptionId).toString()
        return sockets.values.count { it.send(frame) }
    }

    fun preferredRelays(): List<String> =
        DefaultNetworkConfig.rankRelays(
            connections.value.map {
                RelayProbeResult(it.url, it.connected, it.handshakeLatencyMillis)
            }
        ).filter { it.reachable }.map { it.url }

    private fun connect(url: String) {
        if (sockets.containsKey(url)) return
        attempts[url] = android.os.SystemClock.elapsedRealtime()
        val request = Request.Builder().url(url).build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val startedAt = attempts.remove(url) ?: android.os.SystemClock.elapsedRealtime()
                val latency = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                sockets[url] = webSocket
                retryDelays.remove(url)
                updateConnection(url, connected = true, latencyMillis = latency)
                subscriptions.forEach { (id, filterJson) ->
                    runCatching {
                        webSocket.send(JSONArray().put("REQ").put(id).put(JSONObject(filterJson)).toString())
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                mutableIncoming.tryEmit(NostrRelayMessage(url, text))
                val frame = runCatching { JSONArray(text) }.getOrNull() ?: return
                if (frame.length() >= 4 && frame.optString(0) == "OK") {
                    val eventId = frame.optString(1)
                    if (eventId.matches(Regex("[0-9a-fA-F]{64}"))) {
                        mutableAcknowledgements.tryEmit(
                            NostrRelayAck(url, eventId, frame.optBoolean(2), frame.optString(3))
                        )
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                sockets.remove(url, webSocket)
                attempts.remove(url)
                updateConnection(url, connected = false, latencyMillis = null)
                scheduleReconnect(url)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                sockets.remove(url, webSocket)
                updateConnection(url, connected = false, latencyMillis = null)
                scheduleReconnect(url)
            }
        })
        // Keep the handle while the handshake is pending to prevent duplicate attempts.
        sockets.putIfAbsent(url, socket)
    }

    private fun updateConnection(url: String, connected: Boolean, latencyMillis: Long?) {
        mutableConnections.value = mutableConnections.value.map {
            if (it.url == url) it.copy(connected = connected, handshakeLatencyMillis = latencyMillis) else it
        }
        mutableStatus.value = if (mutableConnections.value.any { it.connected }) {
            NostrConnectionStatus.CONNECTED
        } else {
            NostrConnectionStatus.SEARCHING
        }
    }

    private fun scheduleReconnect(url: String) {
        if (!started.get()) return
        scope.launch {
            val previous = retryDelays[url] ?: INITIAL_RETRY_DELAY_MILLIS
            delay(previous)
            if (!sockets.containsKey(url)) connect(url)
            retryDelays[url] = (previous * 2).coerceAtMost(MAX_RETRY_DELAY_MILLIS)
        }
    }

    companion object {
        private const val INITIAL_RETRY_DELAY_MILLIS = 2_000L
        private const val MAX_RETRY_DELAY_MILLIS = 60_000L
    }
}
