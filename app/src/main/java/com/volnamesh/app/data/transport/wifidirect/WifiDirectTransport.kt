package com.volnamesh.app.data.transport.wifidirect

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.transport.MeshTransport
import com.volnamesh.app.domain.mesh.transport.TransportConnectionState
import com.volnamesh.app.domain.mesh.transport.TransportId
import com.volnamesh.app.domain.mesh.transport.TransportStatus
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** On-demand local Wi-Fi Direct socket transport; it never uses an external host. */
@SuppressLint("MissingPermission")
class WifiDirectTransport(
    context: Context,
    private val port: Int = DEFAULT_PORT
) : MeshTransport {
    override val id = TransportId.WIFI_DIRECT
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(TransportStatus())
    override val status = _status.asStateFlow()
    private val _incoming = MutableSharedFlow<MeshPacket>(extraBufferCapacity = 128)
    override val incoming: Flow<MeshPacket> = _incoming.asSharedFlow()
    private val connections = ConcurrentHashMap<String, SocketPacketConnection>()
    private val running = AtomicBoolean(false)
    @Volatile private var channel: WifiP2pManager.Channel? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var receiverRegistered = false
    @Volatile private var connecting = false
    @Volatile private var clientConnecting = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra(
                        WifiP2pManager.EXTRA_WIFI_STATE,
                        WifiP2pManager.WIFI_P2P_STATE_DISABLED
                    ) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    if (!enabled) setDegraded("Wi-Fi Direct is disabled")
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeersAndConnect()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> requestConnectionInfo()
            }
        }
    }

    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            check(manager != null) { "Wi-Fi Direct is not supported on this device" }
            check(hasPermissions()) { "Wi-Fi Direct permissions have not been granted" }
            channel = manager.initialize(appContext, Looper.getMainLooper()) {
                setDegraded("Wi-Fi Direct channel was lost")
            }
            check(channel != null) { "Unable to initialize Wi-Fi Direct" }
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
            _status.value = TransportStatus(TransportConnectionState.DISCOVERING)
            discoverPeers()
        } catch (error: Throwable) {
            running.set(false)
            _status.value = TransportStatus(
                TransportConnectionState.FAILED,
                lastError = error.message ?: "Wi-Fi Direct start failed"
            )
            cleanup()
            throw error
        }
    }

    override suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        channel?.let { current ->
            runCatching { manager?.stopPeerDiscovery(current, null) }
            runCatching { manager?.removeGroup(current, null) }
        }
        cleanup()
        _status.value = TransportStatus(TransportConnectionState.STOPPED)
    }

    override suspend fun send(packet: MeshPacket): Result<Unit> = runCatching {
        check(running.get()) { "Wi-Fi Direct transport is stopped" }
        val payload = MeshPacketCodec.encode(packet)
        val active = connections.values.toList()
        check(active.isNotEmpty()) { "No Wi-Fi Direct socket peers" }
        var sent = 0
        val failures = mutableListOf<Throwable>()
        active.forEach {
            try {
                it.send(payload)
                sent++
            } catch (error: Throwable) {
                failures += error
            }
        }
        check(sent > 0) { failures.firstOrNull()?.message ?: "Wi-Fi Direct send failed" }
    }

    private fun discoverPeers() {
        val currentManager = manager ?: return
        val currentChannel = channel ?: return
        if (!running.get()) return
        _status.value = _status.value.copy(state = TransportConnectionState.DISCOVERING)
        currentManager.discoverPeers(currentChannel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = Unit
            override fun onFailure(reason: Int) = setDegraded("Peer discovery failed: $reason")
        })
    }

    private fun requestPeersAndConnect() {
        val currentManager = manager ?: return
        val currentChannel = channel ?: return
        if (!running.get() || connecting || connections.isNotEmpty()) return
        currentManager.requestPeers(currentChannel) { peers ->
            val candidate = peers.deviceList.firstOrNull {
                it.status == WifiP2pDevice.AVAILABLE || it.status == WifiP2pDevice.CONNECTED
            } ?: return@requestPeers
            connect(candidate)
        }
    }

    private fun connect(device: WifiP2pDevice) {
        val currentManager = manager ?: return
        val currentChannel = channel ?: return
        if (!running.get() || connecting || !hasPermissions()) return
        connecting = true
        _status.value = _status.value.copy(state = TransportConnectionState.CONNECTING)
        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            groupOwnerIntent = 7
        }
        currentManager.connect(currentChannel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                requestConnectionInfo()
            }
            override fun onFailure(reason: Int) {
                connecting = false
                setDegraded("Wi-Fi Direct connect failed: $reason")
            }
        })
    }

    private fun requestConnectionInfo() {
        val currentManager = manager ?: return
        val currentChannel = channel ?: return
        if (!running.get()) return
        currentManager.requestConnectionInfo(currentChannel) { info ->
            if (!info.groupFormed) {
                connecting = false
                return@requestConnectionInfo
            }
            connecting = false
            if (info.isGroupOwner) startGroupOwnerServer() else connectToGroupOwner(info)
        }
    }

    private fun startGroupOwnerServer() {
        if (serverSocket != null || !running.get()) return
        scope.launch {
            try {
                val listener = ServerSocket(port)
                serverSocket = listener
                _status.value = _status.value.copy(state = TransportConnectionState.CONNECTED)
                while (running.get() && !listener.isClosed) {
                    val socket = listener.accept()
                    attachSocket(socket)
                }
            } catch (error: Throwable) {
                if (running.get()) setDegraded(error.message ?: "Wi-Fi Direct server failed")
            }
        }
    }

    private fun connectToGroupOwner(info: WifiP2pInfo) {
        if (clientConnecting || connections.isNotEmpty() || !running.get()) return
        clientConnecting = true
        scope.launch {
            var lastError: Throwable? = null
            repeat(CONNECT_RETRIES) {
                val socket = Socket()
                try {
                    socket.connect(InetSocketAddress(info.groupOwnerAddress, port), CONNECT_TIMEOUT_MS)
                    attachSocket(socket)
                    clientConnecting = false
                    return@launch
                } catch (error: Throwable) {
                    lastError = error
                    runCatching { socket.close() }
                    delay(RETRY_DELAY_MS)
                }
            }
            clientConnecting = false
            setDegraded(lastError?.message ?: "Unable to connect to Wi-Fi Direct group owner")
        }
    }

    private fun attachSocket(socket: Socket) {
        val key = socket.remoteSocketAddress?.toString() ?: UUID.randomUUID().toString()
        val connection = SocketPacketConnection(
            input = socket.getInputStream(),
            output = socket.getOutputStream(),
            closeAction = { socket.close() },
            scope = scope,
            onFrame = { frame -> _incoming.emit(MeshPacketCodec.decode(frame)) },
            onClosed = {
                connections.remove(key)
                if (running.get() && connections.isEmpty()) {
                    _status.value = _status.value.copy(state = TransportConnectionState.DEGRADED)
                } else {
                    updatePeerCount()
                }
            }
        )
        connections[key] = connection
        connection.start()
        updatePeerCount()
    }

    private fun updatePeerCount() {
        _status.value = _status.value.copy(
            state = if (connections.isNotEmpty()) TransportConnectionState.CONNECTED
                else TransportConnectionState.DISCOVERING,
            connectedPeers = connections.size
        )
    }

    private fun setDegraded(message: String) {
        _status.value = _status.value.copy(
            state = TransportConnectionState.DEGRADED,
            lastError = message
        )
    }

    private fun hasPermissions(): Boolean {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_WIFI_STATE,
            Manifest.permission.CHANGE_WIFI_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            permissions += Manifest.permission.ACCESS_FINE_LOCATION
        }
        return permissions.all {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun cleanup() {
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(receiver) }
            receiverRegistered = false
        }
        runCatching { serverSocket?.close() }
        serverSocket = null
        connections.values.forEach(SocketPacketConnection::close)
        connections.clear()
    }

    companion object {
        const val DEFAULT_PORT = 45_454
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val CONNECT_RETRIES = 8
        private const val RETRY_DELAY_MS = 400L
    }
}
