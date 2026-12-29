package com.volnamesh.app.data.transport.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.WpsInfo
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.transport.MeshTransport
import com.volnamesh.app.domain.transport.MeshTransportDiagnostics
import com.volnamesh.app.domain.transport.MeshTransportId
import com.volnamesh.app.domain.transport.TransportStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap

/**
 * Local high-throughput Wi-Fi Direct transport. It does not provide Internet routing.
 *
 * Peer discovery and connection are explicit: the UI (Stage 5) selects a discovered
 * peer and calls connectTo(). The negotiated group owner hosts the TCP listener on a
 * fixed local port; the other peer connects to that address.
 */
@SuppressLint("MissingPermission")
class WifiDirectTransport(
    context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : MeshTransport, MeshTransportDiagnostics {
    private val appContext = context.applicationContext
    private val wifiP2pManager = appContext.getSystemService(Context.WIFI_P2P_SERVICE)
        as? WifiP2pManager

    override val id: MeshTransportId = MeshTransportId.WIFI_DIRECT

    private val mutableState = MutableStateFlow(TransportStatus.STOPPED)
    private val mutableDiagnosticMessage = MutableStateFlow<String?>(null)
    override val diagnosticMessage: StateFlow<String?> = mutableDiagnosticMessage
    override val state: StateFlow<TransportStatus> = mutableState

    private val mutableIncoming = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = INCOMING_CAPACITY
    )
    override val incomingPackets: SharedFlow<ByteArray> = mutableIncoming.asSharedFlow()

    private val mutablePeers = MutableStateFlow<List<WifiDirectPeer>>(emptyList())
    val peers: StateFlow<List<WifiDirectPeer>> = mutablePeers
    // Wi-Fi being enabled does not imply Wi-Fi Direct is enabled. Until Android
    // reports WIFI_P2P_STATE_CHANGED, expose false rather than a misleading Wi-Fi proxy.
    private val mutableP2pEnabled = MutableStateFlow(false)
    val p2pEnabled: StateFlow<Boolean> = mutableP2pEnabled
    private val mutableGroupFormed = MutableStateFlow(false)
    val groupFormed: StateFlow<Boolean> = mutableGroupFormed
    val connectedPeerCount: Int
        get() = serverPeerSockets.size + if (activeSocket?.isConnected == true && activeSocket?.isClosed == false) 1 else 0

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val sendMutex = Mutex()
    private val started = AtomicBoolean(false)
    private val connectionInfoGeneration = AtomicLong(0L)

    @Volatile
    private var channel: WifiP2pManager.Channel? = null

    @Volatile
    private var activeSocket: Socket? = null

    // A group owner may accept multiple Wi-Fi Direct clients concurrently.
    private val serverPeerSockets = ConcurrentHashMap<Socket, Unit>()
    private val serverPeerReaderJobs = ConcurrentHashMap<Socket, Job>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var receiverRegistered = false

    private var serverJob: Job? = null
    private var clientJob: Job? = null
    private var peerDiscoveryRecoveryJob: Job? = null
    private var connectionFormationWatchdogJob: Job? = null

    @Volatile
    private var clientHostAddress: String? = null
    private var receiver: BroadcastReceiver? = null

    override suspend fun start() {
        if (!started.compareAndSet(false, true)) return
        mutableDiagnosticMessage.value = null
        mutableState.value = TransportStatus.CONNECTING
        try {
            checkPermissions()
            val manager = requireNotNull(wifiP2pManager) {
                "Wi-Fi Direct is not supported by this Android device"
            }
            channel = manager.initialize(
                appContext,
                Looper.getMainLooper()
            ) {
                mutableState.value = TransportStatus.DEGRADED
            }

            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
            }
            receiver = createReceiver()
            ContextCompat.registerReceiver(
                appContext,
                requireNotNull(receiver),
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true

            discoverPeers()
            schedulePeerDiscoveryRecovery()
        } catch (exception: Exception) {
            started.set(false)
            mutableDiagnosticMessage.value = exception.message?.take(240) ?: exception.javaClass.simpleName
            mutableState.value = TransportStatus.FAILED
            unregisterReceiver()
            throw exception
        }
    }

    override suspend fun stop() {
        if (!started.getAndSet(false)) return

        // Close blocking socket operations before joining their coroutines.
        // Cancellation alone cannot interrupt a blocking Socket read.
        closeActiveSocket()
        WifiDirectSocketState.closeServerPeerSockets(serverPeerSockets)
        closeServerSocket()
        closeServerPeerReaders()
        peerDiscoveryRecoveryJob?.cancelAndJoin()
        peerDiscoveryRecoveryJob = null
        connectionFormationWatchdogJob?.cancelAndJoin()
        connectionFormationWatchdogJob = null
        serverJob?.cancelAndJoin()
        clientJob?.cancelAndJoin()
        serverJob = null
        clientJob = null
        clientHostAddress = null
        unregisterReceiver()
        mutablePeers.value = emptyList()
        mutableGroupFormed.value = false

        val manager = wifiP2pManager
        val activeChannel = channel
        if (manager != null && activeChannel != null) {
            runCatching {
                manager.removeGroup(activeChannel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = Unit
                    override fun onFailure(reason: Int) = Unit
                })
            }
        }
        channel = null
        mutableState.value = TransportStatus.STOPPED
    }

    /** Start a Wi-Fi Direct connection to one of the discovered peer addresses. */
    suspend fun discoverPeersNow() {
        check(started.get()) { "Mesh transport is not running yet" }
        checkPermissions()
        discoverPeers()
    }

    suspend fun connectTo(peerAddress: String): Boolean {
        require(MAC_ADDRESS.matches(peerAddress)) { "Invalid Wi-Fi Direct peer address" }
        check(started.get()) { "Wi-Fi Direct transport is not running" }
        checkPermissions()

        val manager = requireNotNull(wifiP2pManager)
        val activeChannel = requireNotNull(channel)
        // Stop periodic discovery while Android processes this explicit connection request.
        // Running discoverPeers concurrently can itself keep the P2P service in BUSY state.
        peerDiscoveryRecoveryJob?.cancel()
        peerDiscoveryRecoveryJob = null
        connectionFormationWatchdogJob?.cancel()
        connectionFormationWatchdogJob = null
        mutableState.value = TransportStatus.CONNECTING

        try {
            var attempt = 0
            while (true) {
                val failureReason = withTimeout(CONNECT_ACTION_TIMEOUT_MS) {
                    kotlinx.coroutines.suspendCancellableCoroutine<Int?> { continuation ->
                        val config = WifiP2pConfig().apply {
                            deviceAddress = peerAddress
                            wps.setup = WpsInfo.PBC
                        }
                        manager.connect(activeChannel, config, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                if (continuation.isActive) continuation.resumeWith(Result.success(null))
                            }

                            override fun onFailure(reason: Int) {
                                if (continuation.isActive) continuation.resumeWith(Result.success(reason))
                            }
                        })
                    }
                }
                if (failureReason == null) {
                    // Android accepting the request does not guarantee a P2P group forms.
                    // Resume discovery if the asynchronous group-formation broadcast never arrives.
                    connectionFormationWatchdogJob?.cancel()
                    connectionFormationWatchdogJob = scope.launch {
                        delay(CONNECT_GROUP_FORMATION_TIMEOUT_MS)
                        if (started.get() && !mutableGroupFormed.value) {
                            mutableDiagnosticMessage.value =
                                "Wi-Fi Direct: группа не сформирована; возобновляю поиск устройств"
                            mutableState.value = TransportStatus.DEGRADED
                            schedulePeerDiscoveryRecovery()
                        }
                    }
                    return true
                }
                if (failureReason != WifiP2pManager.BUSY || attempt >= MAX_CONNECT_BUSY_RETRIES) {
                    mutableState.value = TransportStatus.DEGRADED
                    mutableDiagnosticMessage.value = when (failureReason) {
                        WifiP2pManager.P2P_UNSUPPORTED ->
                            "Wi-Fi Direct: устройство не поддерживает подключение P2P"
                        WifiP2pManager.ERROR ->
                            "Wi-Fi Direct: системная ошибка при подключении"
                        WifiP2pManager.BUSY ->
                            "Wi-Fi Direct: служба занята; повторите подключение позже"
                        else ->
                            "Wi-Fi Direct: Android отклонил подключение (код $failureReason)"
                    }
                    schedulePeerDiscoveryRecovery()
                    return false
                }
                // BUSY is transient while Android completes discovery/another P2P action.
                // Retry only this explicitly selected peer, with a small bounded backoff.
                delay(CONNECT_BUSY_RETRY_BASE_DELAY_MS * (attempt + 1))
                attempt++
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            schedulePeerDiscoveryRecovery()
            throw exception
        }
    }

    override suspend fun send(encodedPacket: ByteArray): Boolean {
        if (!started.get() || encodedPacket.isEmpty() ||
            encodedPacket.size > SocketFrameCodec.MAX_FRAME_BYTES
        ) return false

        // Decode before sending so malformed frames cannot use the local socket as a relay.
        runCatching { MeshPacketCodec.decode(encodedPacket) }.getOrNull() ?: return false
        return sendMutex.withLock {
            withContext(dispatcher) {
                val groupOwnerTargets = serverPeerSockets.keys.toList()
                val sendingToGroupPeers = groupOwnerTargets.isNotEmpty()
                val targets = groupOwnerTargets.ifEmpty { listOfNotNull(activeSocket) }
                val result = SocketFrameFanOut.send(
                    peers = targets,
                    payload = encodedPacket,
                    isCurrent = { socket ->
                        if (sendingToGroupPeers) {
                            serverPeerSockets.containsKey(socket)
                        } else {
                            activeSocket === socket
                        }
                    }
                )
                result.failedSockets.forEach { socket ->
                    serverPeerSockets.remove(socket)
                    if (activeSocket === socket) activeSocket = null
                    runCatching { socket.close() }
                }
                if (!result.delivered && started.get()) {
                    mutableState.value = TransportStatus.DEGRADED
                }
                result.delivered
            }
        }
    }

    private fun checkPermissions() {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = required.filter {
            ContextCompat.checkSelfPermission(appContext, it) != PackageManager.PERMISSION_GRANTED
        }
        check(missing.isEmpty()) {
            "Missing runtime permissions for Wi-Fi Direct: ${missing.joinToString()}"
        }
    }

    private suspend fun discoverPeers() {
        val manager = requireNotNull(wifiP2pManager)
        val activeChannel = requireNotNull(channel)
        withContext(Dispatchers.Main.immediate) {
            manager.discoverPeers(activeChannel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (started.get()) {
                        mutableDiagnosticMessage.value = null
                        mutableState.value = if (hasConnectedPeerSocket()) {
                            TransportStatus.CONNECTED
                        } else {
                            TransportStatus.DEGRADED
                        }
                    }
                }

                override fun onFailure(reason: Int) {
                    if (!started.get()) return
                    mutableDiagnosticMessage.value = when (reason) {
                        WifiP2pManager.ERROR ->
                            "Wi-Fi Direct: системная ошибка при запуске поиска устройств"
                        WifiP2pManager.P2P_UNSUPPORTED ->
                            "Wi-Fi Direct: устройство не поддерживает Wi-Fi P2P"
                        WifiP2pManager.BUSY ->
                            "Wi-Fi Direct: служба занята; повторите поиск позже"
                        else ->
                            "Wi-Fi Direct: Android отклонил запуск поиска (код $reason)"
                    }
                    mutableState.value = TransportStatus.DEGRADED
                }
            })
        }
    }

    private fun createReceiver(): BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(
                        WifiP2pManager.EXTRA_WIFI_STATE,
                        WifiP2pManager.WIFI_P2P_STATE_DISABLED
                    )
                    mutableP2pEnabled.value = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    if (state == WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        schedulePeerDiscoveryRecovery()
                    } else {
                        peerDiscoveryRecoveryJob?.cancel()
                        peerDiscoveryRecoveryJob = null
                    }
                    mutableState.value = if (
                        started.get() && hasConnectedPeerSocket()
                    ) TransportStatus.CONNECTED else TransportStatus.DEGRADED
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> requestConnectionInfo()

                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> Unit
            }
        }
    }

    /**
     * Android peer discovery is a one-shot operation. Keep refreshing the nearby-peer
     * list while no P2P group exists so a transient radio/group loss does not leave the
     * UI showing a permanently stale scan. This deliberately does not auto-connect:
     * the user still chooses the peer and confirms the P2P connection.
     */
    private fun schedulePeerDiscoveryRecovery() {
        if (!started.get() || mutableGroupFormed.value || peerDiscoveryRecoveryJob?.isActive == true) return
        peerDiscoveryRecoveryJob = scope.launch {
            while (started.get() && !mutableGroupFormed.value &&
                kotlinx.coroutines.currentCoroutineContext().isActive
            ) {
                delay(PEER_DISCOVERY_RETRY_DELAY_MS)
                if (!started.get() || mutableGroupFormed.value) break
                try {
                    discoverPeers()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    mutableDiagnosticMessage.value =
                        "Wi-Fi Direct: повторный поиск не удался: ${exception.message ?: exception.javaClass.simpleName}"
                    mutableState.value = TransportStatus.DEGRADED
                }
            }
        }
    }

    private fun requestPeers() {
        val manager = wifiP2pManager ?: return
        val activeChannel = channel ?: return
        runCatching {
            manager.requestPeers(activeChannel) { deviceList: WifiP2pDeviceList? ->
                mutablePeers.value = deviceList?.deviceList
                    ?.map { WifiDirectPeer(it.deviceAddress, it.deviceName, it.status) }
                    ?.sortedBy { it.address }
                    .orEmpty()
            }
        }.onFailure {
            mutableState.value = TransportStatus.DEGRADED
        }
    }

    private fun requestConnectionInfo() {
        val generation = connectionInfoGeneration.incrementAndGet()
        val manager = wifiP2pManager ?: return
        val activeChannel = channel ?: return
        runCatching {
            manager.requestConnectionInfo(activeChannel) { info: WifiP2pInfo? ->
                if (!started.get() || connectionInfoGeneration.get() != generation) {
                    return@requestConnectionInfo
                }
                mutableGroupFormed.value = info?.groupFormed == true
                if (info == null || !info.groupFormed) {
                    // A lost P2P group invalidates the previous discovery snapshot. Clear it
                    // so the UI cannot offer stale devices while Android refreshes discovery.
                    mutablePeers.value = emptyList()
                    schedulePeerDiscoveryRecovery()
                    scope.launch {
                        if (started.get() && connectionInfoGeneration.get() == generation) {
                            closeSocketJobs()
                        }
                    }
                    if (started.get()) mutableState.value = TransportStatus.DEGRADED
                    return@requestConnectionInfo
                }
                peerDiscoveryRecoveryJob?.cancel()
                peerDiscoveryRecoveryJob = null
                connectionFormationWatchdogJob?.cancel()
                connectionFormationWatchdogJob = null
                mutableState.value = TransportStatus.DEGRADED
                if (info.isGroupOwner) {
                    startGroupOwnerServer()
                } else {
                    val host = info.groupOwnerAddress?.hostAddress ?: return@requestConnectionInfo
                    connectToGroupOwner(host)
                }
            }
        }.onFailure {
            mutableState.value = TransportStatus.DEGRADED
        }
    }

    private fun startGroupOwnerServer() {
        val existingServer = serverSocket
        if (serverJob?.isActive == true &&
            existingServer?.isBound == true &&
            !existingServer.isClosed
        ) return

        // A cancelled server job can remain active briefly while its coroutine unwinds.
        // Do not mistake that transition window for a healthy listener: cancel it and
        // make the replacement wait for the old job to finish before binding the port.
        val previousServerJob = serverJob
        previousServerJob?.cancel()
        val previousClientJob = clientJob
        previousClientJob?.cancel()
        closeActiveSocket()
        WifiDirectSocketState.closeServerPeerSockets(serverPeerSockets)
        closeServerSocket()
        serverJob = scope.launch {
            previousServerJob?.join()
            previousClientJob?.join()
            closeServerPeerReaders()
            closeServerSocket()
            withContext(dispatcher) {
                val server = try {
                    ServerSocket().apply {
                        reuseAddress = true
                        soTimeout = SERVER_ACCEPT_POLL_MS
                        bind(InetSocketAddress(SERVER_PORT))
                    }
                } catch (_: IOException) {
                    mutableState.value = TransportStatus.DEGRADED
                    return@withContext
                }
                serverSocket = server

                try {
                    while (started.get() && kotlinx.coroutines.currentCoroutineContext().isActive) {
                        try {
                            val socket = server.accept().apply {
                                tcpNoDelay = true
                            }
                            // accept() may return concurrently with a role switch or stop.
                            // Never register a peer from a listener that is no longer current.
                            if (!started.get() ||
                                !kotlinx.coroutines.currentCoroutineContext().isActive ||
                                serverSocket !== server
                            ) {
                                runCatching { socket.close() }
                                break
                            }
                            if (serverPeerSockets.size >= MAX_SERVER_PEERS) {
                                // Bound peer sockets so a noisy or hostile local client
                                // cannot exhaust this service's resources.
                                runCatching { socket.close() }
                            } else {
                                serverPeerSockets[socket] = Unit
                                mutableState.value = TransportStatus.CONNECTED
                                // Register the reader before it starts so role transitions can join it.
                                val readerJob = scope.launch(start = CoroutineStart.LAZY) {
                                    try {
                                        readSocketLoop(socket)
                                    } finally {
                                        serverPeerReaderJobs.remove(socket)
                                    }
                                }
                                serverPeerReaderJobs[socket] = readerJob
                                readerJob.start()
                            }
                        } catch (_: SocketTimeoutException) {
                            // Poll cancellation and service lifecycle.
                        } catch (_: SocketException) {
                            break
                        } catch (_: IOException) {
                            if (!started.get()) break
                            mutableState.value = TransportStatus.DEGRADED
                            // Avoid a tight accept/error loop if the listener encounters
                            // a transient I/O failure that is not a socket-close event.
                            kotlinx.coroutines.delay(SERVER_ERROR_RETRY_DELAY_MS)
                        }
                    }
                } finally {
                    runCatching { server.close() }
                    if (serverSocket === server) serverSocket = null
                }
            }
        }
    }

    private fun connectToGroupOwner(hostAddress: String) {
        val existingClient = clientJob
        if (existingClient?.isActive == true && clientHostAddress == hostAddress) return

        // A changed group-owner address means this is a different Wi-Fi Direct group.
        // Tear down the old client socket/job rather than keeping a stale connection.
        val previousClientJob = existingClient
        previousClientJob?.cancel()
        closeActiveSocket()
        val previousServerJob = serverJob
        previousServerJob?.cancel()
        // Stop accepting and close old group-owner peer readers before client role starts.
        closeServerSocket()
        WifiDirectSocketState.closeServerPeerSockets(serverPeerSockets)
        clientHostAddress = hostAddress
        clientJob = scope.launch {
            previousClientJob?.join()
            previousServerJob?.join()
            closeServerPeerReaders()
            withContext(dispatcher) {
                var retryDelayMs = CLIENT_RETRY_DELAY_MS
                while (started.get() &&
                    kotlinx.coroutines.currentCoroutineContext().isActive
                ) {
                    val socket = Socket()
                    val connectionStartedAt = android.os.SystemClock.elapsedRealtime()
                    try {
                        socket.connect(
                            InetSocketAddress(hostAddress, SERVER_PORT),
                            SOCKET_CONNECT_TIMEOUT_MS
                        )
                        socket.tcpNoDelay = true
                        closeActiveSocket()
                        activeSocket = socket
                        mutableState.value = TransportStatus.CONNECTED
                        readSocketLoop(socket)
                        if (!started.get()) break
                        mutableState.value = TransportStatus.DEGRADED
                        val connectionDuration =
                            android.os.SystemClock.elapsedRealtime() - connectionStartedAt
                        retryDelayMs = if (connectionDuration >= STABLE_CONNECTION_RESET_MS) {
                            CLIENT_RETRY_DELAY_MS
                        } else {
                            (retryDelayMs * 2).coerceAtMost(MAX_CLIENT_RETRY_DELAY_MS)
                        }
                    } catch (cancelled: CancellationException) {
                        runCatching { socket.close() }
                        throw cancelled
                    } catch (_: IOException) {
                        runCatching { socket.close() }
                        retryDelayMs =
                            (retryDelayMs * 2).coerceAtMost(MAX_CLIENT_RETRY_DELAY_MS)
                    }
                    if (started.get()) {
                        mutableState.value = TransportStatus.DEGRADED
                        kotlinx.coroutines.delay(retryDelayMs)
                    }
                }
            }
        }
    }

    private suspend fun readSocketLoop(socket: Socket) {
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        try {
            while (started.get() &&
                kotlinx.coroutines.currentCoroutineContext().isActive &&
                !socket.isClosed
            ) {
                val frame = try {
                    SocketFrameCodec.readFrame(input)
                } catch (_: IOException) {
                    break
                } catch (_: IllegalArgumentException) {
                    break
                }

                // MeshPacketCodec applies stricter protocol bounds after transport framing.
                val valid = runCatching { MeshPacketCodec.decode(frame) }.isSuccess
                if (valid) mutableIncoming.emit(frame)
            }
        } finally {
            runCatching { socket.close() }
            serverPeerSockets.remove(socket)
            serverPeerReaderJobs.remove(socket)
            if (activeSocket === socket) activeSocket = null
            if (started.get() && serverPeerSockets.isEmpty() && activeSocket == null) {
                mutableState.value = TransportStatus.DEGRADED
            }
        }
    }

    private suspend fun closeSocketJobs() {
        // Unblock accept/read calls before waiting for the corresponding jobs.
        closeActiveSocket()
        WifiDirectSocketState.closeServerPeerSockets(serverPeerSockets)
        closeServerSocket()
        closeServerPeerReaders()
        serverJob?.cancelAndJoin()
        clientJob?.cancelAndJoin()
        serverJob = null
        clientJob = null
    }

    private suspend fun closeServerPeerReaders() {
        val readers = serverPeerReaderJobs.values.toList()
        readers.forEach { it.cancelAndJoin() }
        serverPeerReaderJobs.clear()
    }

    private fun hasConnectedPeerSocket(): Boolean {
        return WifiDirectSocketState.hasConnectedPeerSocket(
            activeSocket = activeSocket,
            serverPeerSockets = serverPeerSockets.keys
        )
    }

    private fun closeActiveSocket() {
        val socket = activeSocket
        activeSocket = null
        runCatching { socket?.close() }
    }

    private fun closeServerSocket() {
        val socket = serverSocket
        serverSocket = null
        runCatching { socket?.close() }
    }

    private fun unregisterReceiver() {
        if (!receiverRegistered) return
        receiver?.let { current ->
            runCatching { appContext.unregisterReceiver(current) }
        }
        receiver = null
        receiverRegistered = false
    }

    companion object {
        private const val SERVER_PORT = 43_821
        private const val MAX_SERVER_PEERS = 8
        private const val INCOMING_CAPACITY = 64
        private const val CONNECT_ACTION_TIMEOUT_MS = 12_000L
        private const val CONNECT_GROUP_FORMATION_TIMEOUT_MS = 20_000L
        private const val MAX_CONNECT_BUSY_RETRIES = 2
        private const val CONNECT_BUSY_RETRY_BASE_DELAY_MS = 500L
        private const val SOCKET_CONNECT_TIMEOUT_MS = 3_000
        private const val SERVER_ACCEPT_POLL_MS = 1_000
        private const val SERVER_ERROR_RETRY_DELAY_MS = 1_000L
        private const val PEER_DISCOVERY_RETRY_DELAY_MS = 15_000L
        private const val CLIENT_RETRY_DELAY_MS = 1_000L
        private const val MAX_CLIENT_RETRY_DELAY_MS = 15_000L
        private const val STABLE_CONNECTION_RESET_MS = 10_000L
        private val MAC_ADDRESS = Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")
    }
}

data class WifiDirectPeer(
    val address: String,
    val name: String,
    val status: Int
)
