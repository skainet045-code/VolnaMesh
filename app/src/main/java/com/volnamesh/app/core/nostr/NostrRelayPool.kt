package com.volnamesh.app.core.nostr

import com.volnamesh.app.data.settings.AppSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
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

/** Internet-only Nostr WebSocket pool. It never carries Mesh or PTT traffic. */
@Singleton
class NostrRelayPool @Inject constructor(
    private val settings: AppSettingsStore
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val attempts = ConcurrentHashMap<String, Long>()
    private val retryDelays = ConcurrentHashMap<String, Long>()
    private val reconnectJobs = ConcurrentHashMap<String, Job>()
    private val subscriptions = ConcurrentHashMap<String, String>()
    @Volatile private var configuredRelays: List<String> = DefaultNetworkConfig.nostrRelays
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
        scope.launch {
            settings.nostrRelays.collect { setRelays(it) }
        }
    }

    /** Replace the active relay set; an empty list intentionally disables Nostr relays. */
    fun setRelays(relays: List<String>) {
        val normalized = relays.mapNotNull { DefaultNetworkConfig.normalizeRelayUrl(it) }.distinct()
        val old = configuredRelays.toSet()
        val next = normalized.toSet()
        configuredRelays = normalized
        mutableConnections.value = normalized.map { url ->
            mutableConnections.value.firstOrNull { it.url == url } ?: NostrRelayConnection(url, false)
        }
        (old - next).forEach { url ->
            reconnectJobs.remove(url)?.cancel()
            attempts.remove(url)
            retryDelays.remove(url)
            sockets.remove(url)?.close(1000, "Relay removed")
        }
        updateStatus()
        if (started.get()) (next - old).forEach(::connect)
    }

    fun publishEvent(eventJson: String): Int {
        val event = runCatching { JSONObject(eventJson) }.getOrNull() ?: return 0
        val frame = JSONArray().put("EVENT").put(event).toString()
        return configuredRelays.count { url -> sockets[url]?.send(frame) == true }
    }

    fun subscribe(subscriptionId: String, filterJson: String): Int {
        require(subscriptionId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Invalid Nostr subscription ID" }
        val filter = JSONObject(filterJson)
        subscriptions[subscriptionId] = filter.toString()
        val frame = JSONArray().put("REQ").put(subscriptionId).put(filter).toString()
        return configuredRelays.count { url -> sockets[url]?.send(frame) == true }
    }

    fun closeSubscription(subscriptionId: String): Int {
        subscriptions.remove(subscriptionId)
        val frame = JSONArray().put("CLOSE").put(subscriptionId).toString()
        return configuredRelays.count { url -> sockets[url]?.send(frame) == true }
    }

    fun preferredRelays(): List<String> =
        DefaultNetworkConfig.rankRelays(
            connections.value.map { RelayProbeResult(it.url, it.connected, it.handshakeLatencyMillis) },
            configuredRelays
        ).filter { it.reachable }.map { it.url }

    private fun connect(url: String) {
        if (url !in configuredRelays || sockets.containsKey(url)) return
        attempts[url] = android.os.SystemClock.elapsedRealtime()
        val socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (url !in configuredRelays) {
                    webSocket.close(1000, "Relay removed")
                    return
                }
                val startedAt = attempts.remove(url) ?: android.os.SystemClock.elapsedRealtime()
                val latency = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                sockets[url] = webSocket
                retryDelays.remove(url)
                reconnectJobs.remove(url)?.cancel()
                updateConnection(url, true, latency)
                subscriptions.forEach { (id, filterJson) ->
                    runCatching { webSocket.send(JSONArray().put("REQ").put(id).put(JSONObject(filterJson)).toString()) }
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
                updateConnection(url, false, null)
                scheduleReconnect(url)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                sockets.remove(url, webSocket)
                updateConnection(url, false, null)
                scheduleReconnect(url)
            }
        })
        sockets.putIfAbsent(url, socket)
    }

    private fun updateConnection(url: String, connected: Boolean, latencyMillis: Long?) {
        if (url !in configuredRelays) return
        mutableConnections.value = mutableConnections.value.map {
            if (it.url == url) it.copy(connected = connected, handshakeLatencyMillis = latencyMillis) else it
        }
        updateStatus()
    }

    private fun updateStatus() {
        mutableStatus.value = if (mutableConnections.value.any { it.connected }) {
            NostrConnectionStatus.CONNECTED
        } else NostrConnectionStatus.SEARCHING
    }

    private fun scheduleReconnect(url: String) {
        if (!started.get() || url !in configuredRelays) return
        reconnectJobs.remove(url)?.cancel()
        reconnectJobs[url] = scope.launch {
            val previous = retryDelays[url] ?: INITIAL_RETRY_DELAY_MILLIS
            delay(previous)
            if (url in configuredRelays && !sockets.containsKey(url)) connect(url)
            retryDelays[url] = (previous * 2).coerceAtMost(MAX_RETRY_DELAY_MILLIS)
        }
    }

    companion object {
        private const val INITIAL_RETRY_DELAY_MILLIS = 2_000L
        private const val MAX_RETRY_DELAY_MILLIS = 60_000L
    }
}
