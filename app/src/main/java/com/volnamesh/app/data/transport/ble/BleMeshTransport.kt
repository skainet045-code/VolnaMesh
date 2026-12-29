package com.volnamesh.app.data.transport.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.core.power.PowerProfile
import com.volnamesh.app.domain.mesh.BleIdentityHello
import com.volnamesh.app.domain.mesh.BleIdentityHandshakeSession
import com.volnamesh.app.domain.mesh.BleHandshakeRole
import com.volnamesh.app.domain.mesh.BleIdentityHandshakeV2
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.NodeIdentityFingerprint
import com.volnamesh.app.domain.mesh.PacketFragmenter
import com.volnamesh.app.domain.transport.MeshTransport
import com.volnamesh.app.domain.transport.MeshTransportDiagnostics
import com.volnamesh.app.domain.transport.MeshTransportId
import com.volnamesh.app.domain.transport.TransportStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * BLE discovery + GATT packet transport. Screen-off scanning is balanced/best-effort;
 * Android Doze and OEM policies may still delay or suspend discovery.
 *
 * Coded PHY and TX power are requested only when hardware capabilities allow it.
 * The actual PHY is reported separately from the requested mode.
 */
@SuppressLint("MissingPermission")
class BleMeshTransport(
    context: Context,
    private val nodeId: String,
    private val identityStore: NodeIdentityStore,
    initialRadioMode: BleRadioMode = BleRadioMode.TURBO
) : MeshTransport, MeshTransportDiagnostics {
    private val appContext = context.applicationContext
    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager.adapter

    init {
        require(nodeId.matches(Regex("[a-fA-F0-9]{16}"))) {
            "nodeId must be an 8-byte hexadecimal identifier"
        }
    }

    override val id: MeshTransportId = MeshTransportId.BLE

    private val mutableState = MutableStateFlow(TransportStatus.STOPPED)
    private val mutableDiagnosticMessage = MutableStateFlow<String?>(null)
    override val diagnosticMessage: StateFlow<String?> = mutableDiagnosticMessage.asStateFlow()
    override val state: StateFlow<TransportStatus> = mutableState

    private val mutableIncoming = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = INCOMING_PACKET_CAPACITY
    )
    override val incomingPackets: SharedFlow<ByteArray> = mutableIncoming.asSharedFlow()

    private val mutablePeerCount = MutableStateFlow(0)
    val peerCount: StateFlow<Int> = mutablePeerCount

    private val mutableNearbyPeers = MutableStateFlow<List<BleDiscoveredPeer>>(emptyList())
    val nearbyPeers: StateFlow<List<BleDiscoveredPeer>> = mutableNearbyPeers.asStateFlow()
    val isBluetoothEnabled: Boolean get() = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
    val currentRadioMode: BleRadioMode get() = radioMode
    val configuredRadioMode: BleRadioMode get() = configuredRadioModeValue

    private val mutableActualPhy = MutableStateFlow("не согласован")
    val actualPhy: StateFlow<String> = mutableActualPhy

    private val mutableSosBeaconAddresses = MutableStateFlow<Set<String>>(emptySet())
    val sosBeaconAddresses: StateFlow<Set<String>> = mutableSosBeaconAddresses

    private val capabilities: BleCapabilities? = adapter?.let(BleCapabilities::fromAdapter)
    val hardwareCapabilities: BleCapabilities? get() = capabilities
    val currentScanMode: BleScanMode get() = scanMode
    private val reassembler = BlePeerPacketReassembly()
    private val inboundPacketLock = Any()
    private val connectedGattPeers = ConcurrentHashMap<String, GattPeer>()
    private val connectingAddresses = ConcurrentHashMap.newKeySet<String>()
    private val connectionReservationLock = Any()
    private val connectionAttempts = BleConnectionAttemptRegistry()
    private val reconnectBackoff = BleReconnectBackoff()
    private val serverPeers = ConcurrentHashMap.newKeySet<String>()
    private val discoveredAddresses = ConcurrentHashMap.newKeySet<String>()
    private val sosBeaconLastSeen = ConcurrentHashMap<String, Long>()
    private val serverIdentityHellos = ConcurrentHashMap<String, ByteArray>()
    private val serverHandshakeSessions = ConcurrentHashMap<String, BleIdentityHandshakeSession>()
    private val serverHandshakeProofs = ConcurrentHashMap<String, ByteArray>()
    private val serverAuthenticatedPeers = ConcurrentHashMap.newKeySet<String>()
    private val serverHandshakeStartedAt = ConcurrentHashMap<String, Long>()
    private val serverIdentityReassemblers = ConcurrentHashMap<String, BleIdentityFragmentReassembler>()
    private val serverIdentityFragmentStartedAt = ConcurrentHashMap<String, Long>()
    private val identityNonceRandom = SecureRandom()
    private val peerExpiryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var peerExpiryJob: Job? = null
    private var scanRecoveryJob: Job? = null
    private var scanRecoveryGeneration = 0L
    private val scanRecoveryLock = Any()

    @Volatile
    private var running = false

    @Volatile
    private var configuredRadioModeValue = initialRadioMode

    @Volatile
    private var radioMode = initialRadioMode

    @Volatile
    private var powerProfile = PowerProfile.BALANCED

    @Volatile
    private var scanMode = BleScanMode.BALANCED

    @Volatile private var scanScreenInteractive = true
    @Volatile private var scanPttActive = false
    @Volatile private var scanBatteryPercent = 100
    @Volatile private var scanBatteryLow = false

    @Volatile
    private var currentBeaconData = ByteArray(0)

    @Volatile
    private var sosActive = false

    @Volatile
    private var scanUsesExtendedPhy = false

    private var gattServer: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var advertisingSet: AdvertisingSet? = null

    private enum class ClientHandshakeStage { NOT_STARTED, CLIENT_HELLO_PENDING, WAITING_FOR_SERVER_PROOF, CLIENT_PROOF_PENDING, COMPLETE }

    private class GattPeer(val gatt: BluetoothGatt, val attemptId: Long) {
        @Volatile var mtu: Int = DEFAULT_ATT_MTU
        @Volatile var characteristic: BluetoothGattCharacteristic? = null
        @Volatile var identityCharacteristic: BluetoothGattCharacteristic? = null
        @Volatile var observedIdentityHello: BleIdentityHello? = null
        @Volatile var handshakeSession: BleIdentityHandshakeSession? = null
        @Volatile var localHandshakeProof: ByteArray? = null
        @Volatile var handshakeStage: ClientHandshakeStage = ClientHandshakeStage.NOT_STARTED
        @Volatile var authenticated: Boolean = false
        @Volatile var servicesDiscoveryStarted: Boolean = false
        @Volatile var serviceDiscoveryFallbackJob: Job? = null
        @Volatile var handshakeTimeoutJob: Job? = null
        @Volatile var connectionTimeoutJob: Job? = null
        @Volatile var identityWriteFragments: List<ByteArray> = emptyList()
        @Volatile var identityWriteFragmentIndex: Int = 0
        @Volatile var pendingWrite: CompletableDeferred<Boolean>? = null
        val writeMutex = Mutex()
    }

    override suspend fun start() {
        if (running) return
        mutableDiagnosticMessage.value = null
        mutableState.value = TransportStatus.CONNECTING
        try {
            checkPermissions()

            val currentAdapter = requireNotNull(adapter) {
                "Bluetooth LE is unavailable on this device"
            }
            check(currentAdapter.isEnabled) {
                "Bluetooth must be enabled before starting Mesh"
            }

            val bleAdvertiser = requireNotNull(currentAdapter.bluetoothLeAdvertiser) {
                "Bluetooth LE advertising is unavailable"
            }
            val bleScanner = requireNotNull(currentAdapter.bluetoothLeScanner) {
                "Bluetooth LE scanning is unavailable"
            }
            advertiser = bleAdvertiser
            scanner = bleScanner

            val server = bluetoothManager.openGattServer(appContext, gattServerCallback)
            checkNotNull(server) { "Unable to open the BLE GATT server" }
            gattServer = server

            val service = createGattService()
            check(server.addService(service)) { "Unable to register the VolnaMesh GATT service" }

            running = true
            startPeerExpiryLoop()
            startAdvertising()
            startScanning()
            updatePeerCount()
        } catch (exception: Exception) {
            synchronized(inboundPacketLock) {
                running = false
                reassembler.clear()
            }
            peerExpiryJob?.cancel()
            peerExpiryJob = null
            stopRadioResources()
            mutableDiagnosticMessage.value = exception.message?.take(240) ?: exception.javaClass.simpleName
            mutableState.value = TransportStatus.FAILED
            throw exception
        }
    }

    override suspend fun stop() {
        synchronized(inboundPacketLock) {
            running = false
            reassembler.clear()
        }
        peerExpiryJob?.cancelAndJoin()
        peerExpiryJob = null
        val recoveryToCancel = synchronized(scanRecoveryLock) {
            scanRecoveryGeneration += 1
            scanRecoveryJob.also { scanRecoveryJob = null }
        }
        recoveryToCancel?.cancelAndJoin()
        stopRadioResources()
        connectedGattPeers.values.toList().forEach { peer ->
            peer.handshakeTimeoutJob?.cancel()
            peer.handshakeTimeoutJob = null
            peer.connectionTimeoutJob?.cancel()
            peer.connectionTimeoutJob = null
            peer.serviceDiscoveryFallbackJob?.cancel()
            peer.serviceDiscoveryFallbackJob = null
            runCatching { peer.gatt.disconnect() }
            runCatching { peer.gatt.close() }
        }
        connectedGattPeers.clear()
        synchronized(connectionReservationLock) {
            connectingAddresses.clear()
            connectionAttempts.clear()
            reconnectBackoff.clear()
        }
        serverPeers.clear()
        serverIdentityHellos.clear()
        serverHandshakeSessions.clear()
        serverHandshakeProofs.clear()
        serverAuthenticatedPeers.clear()
        serverHandshakeStartedAt.clear()
        serverIdentityReassemblers.values.forEach(BleIdentityFragmentReassembler::clear)
        serverIdentityReassemblers.clear()
        serverIdentityFragmentStartedAt.clear()
        discoveredAddresses.clear()
        sosBeaconLastSeen.clear()
        mutableSosBeaconAddresses.value = emptySet()
        mutablePeerCount.value = 0
        mutableNearbyPeers.value = emptyList()
        mutableState.value = TransportStatus.STOPPED
    }

    override suspend fun send(encodedPacket: ByteArray): Boolean {
        checkPermissions()
        if (!running || encodedPacket.isEmpty() ||
            encodedPacket.size > PacketFragmenter.MAX_PACKET_BYTES
        ) return false

        var deliveredToPeer = false
        connectedGattPeers.values.toList().forEach { peer ->
            val mtuPayload = BlePacketFragmentCodec.tryMaxFragmentPayloadBytes(peer.mtu)
                ?: return@forEach
            if (peer.characteristic == null || !peer.authenticated) return@forEach

            val sent = peer.writeMutex.withLock {
                val fragments = runCatching {
                    PacketFragmenter.fragment(encodedPacket, mtuPayload)
                }.getOrNull() ?: return@withLock false

                for (fragment in fragments) {
                    val characteristic = peer.characteristic ?: return@withLock false
                    val frame = runCatching { BlePacketFragmentCodec.encode(fragment) }
                        .getOrNull() ?: return@withLock false
                    val completion = CompletableDeferred<Boolean>()
                    peer.pendingWrite = completion

                    characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    characteristic.value = frame
                    val accepted = runCatching {
                        peer.gatt.writeCharacteristic(characteristic)
                    }.getOrDefault(false)

                    if (!accepted) {
                        peer.pendingWrite = null
                        invalidatePeer(address = peer.gatt.device.address, peer = peer)
                        return@withLock false
                    }

                    val writeSucceeded = withTimeoutOrNull(GATT_WRITE_TIMEOUT_MS) {
                        completion.await()
                    } ?: false
                    peer.pendingWrite = null
                    if (!writeSucceeded) {
                        // A timed-out GATT write may still produce a late callback. Retire
                        // this connection so that callback cannot complete a later write.
                        invalidatePeer(address = peer.gatt.device.address, peer = peer)
                        return@withLock false
                    }
                }
                true
            }

            deliveredToPeer = deliveredToPeer || sent
        }
        return deliveredToPeer
    }

    /** Set the user's requested radio mode; a power profile may temporarily override it. */
    fun setRadioMode(mode: BleRadioMode) {
        if (running) checkPermissions()
        if (configuredRadioModeValue == mode) return
        configuredRadioModeValue = mode
        applyEffectiveRadioMode()
    }

    override fun updatePowerProfile(profile: PowerProfile) {
        if (running) checkPermissions()
        if (powerProfile == profile) return
        powerProfile = profile
        val previousScanMode = scanMode
        updateScanMode()
        val previousRadioMode = radioMode
        applyEffectiveRadioMode()
        if (running && previousRadioMode == radioMode && previousScanMode != scanMode) {
            restartScanning()
        }
    }

    private fun applyEffectiveRadioMode() {
        val effectiveMode = when (powerProfile) {
            PowerProfile.TURBO -> BleRadioMode.TURBO
            PowerProfile.SURVIVAL -> BleRadioMode.ECO
            PowerProfile.BALANCED -> configuredRadioModeValue
        }
        if (radioMode == effectiveMode) return
        radioMode = effectiveMode
        if (!running) return
        stopAdvertising()
        startAdvertising()
        restartScanning()
    }

    /** Update scan duty cycle from screen/PTT/battery lifecycle signals. */
    override fun updateActivityContext(
        screenInteractive: Boolean,
        pttActive: Boolean,
        batteryPercent: Int,
        batteryLow: Boolean
    ) {
        scanScreenInteractive = screenInteractive
        scanPttActive = pttActive
        scanBatteryPercent = batteryPercent
        scanBatteryLow = batteryLow
        updateScanContext(screenInteractive, pttActive, batteryPercent, batteryLow)
    }

    fun updateScanContext(
        screenInteractive: Boolean,
        pttActive: Boolean,
        batteryPercent: Int,
        batteryLow: Boolean
    ) {
        if (running) checkPermissions()
        scanScreenInteractive = screenInteractive
        scanPttActive = pttActive
        scanBatteryPercent = batteryPercent
        scanBatteryLow = batteryLow
        updateScanMode()
    }

    private fun updateScanMode() {
        val nextMode = BleScanPolicy.resolve(
            screenInteractive = scanScreenInteractive,
            pttActive = scanPttActive,
            batteryPercent = scanBatteryPercent,
            batteryLow = scanBatteryLow,
            powerProfile = powerProfile
        )
        if (nextMode == scanMode) return
        scanMode = nextMode
        if (running) restartScanning()
    }

    /**
     * Enables the short SOS advertisement marker. Optional SOS bytes are included
     * only in extended advertising; the legacy scan response carries the SOS flag
     * and compact node ID to remain inside the 31-byte legacy data limit.
     */
    fun setSosBeacon(active: Boolean, payload: ByteArray = ByteArray(0)) {
        if (running) checkPermissions()
        require(payload.size <= MAX_SOS_BEACON_PAYLOAD_BYTES)
        sosActive = active
        currentBeaconData = payload.copyOf()
        if (running) {
            stopAdvertising()
            startAdvertising()
        }
    }

    private fun checkPermissions() {
        val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(appContext, it) != PackageManager.PERMISSION_GRANTED
        }
        check(missing.isEmpty()) {
            "Missing runtime permissions for BLE: ${missing.joinToString()}"
        }
    }


    private fun createLocalIdentityHello(): BleIdentityHello {
        val publicKey = identityStore.getSigningPublicKeyEncoded()
        val fullNodeId = NodeIdentityFingerprint.fullNodeIdForPublicKey(publicKey)
        val nonce = ByteArray(BleIdentityHello.NONCE_BYTES).also(identityNonceRandom::nextBytes)
        return BleIdentityHello(fullNodeId, publicKey, nonce)
    }

    private fun startClientIdentityHandshake(
        address: String,
        attemptId: Long,
        peer: GattPeer
    ) {
        peer.handshakeSession = BleIdentityHandshakeSession(
            localRole = BleHandshakeRole.INITIATOR,
            localHello = createLocalIdentityHello(),
            serviceUuid = SERVICE_UUID,
            startedAtEpochMillis = SystemClock.elapsedRealtime()
        )
        peer.handshakeTimeoutJob?.cancel()
        peer.handshakeTimeoutJob = peerExpiryScope.launch {
            delay(BleIdentityHandshakeSession.DEFAULT_TIMEOUT_MILLIS)
            if (running && !peer.authenticated &&
                connectedGattPeers[address] === peer
            ) invalidatePeer(address, peer)
        }
        val characteristic = peer.identityCharacteristic ?: return invalidatePeer(address, peer)
        if (!runCatching { peer.gatt.readCharacteristic(characteristic) }.getOrDefault(false)) {
            invalidatePeer(address, peer)
        }
    }

    private fun startServiceDiscovery(peer: GattPeer) {
        peer.serviceDiscoveryFallbackJob?.cancel()
        peer.serviceDiscoveryFallbackJob = null
        if (peer.servicesDiscoveryStarted) return
        peer.servicesDiscoveryStarted = true
        val started = runCatching { peer.gatt.discoverServices() }.getOrDefault(false)
        if (!started) {
            peer.servicesDiscoveryStarted = false
            mutableDiagnosticMessage.value =
                "BLE: Android не принял запрос обнаружения GATT-сервисов; повторите поиск устройств"
        }
    }

    private fun handleClientIdentityRead(
        address: String,
        attemptId: Long,
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int
    ) {
        if (!connectionAttempts.isCurrent(address, attemptId)) return
        val peer = connectedGattPeers[address] ?: return
        if (peer.gatt !== gatt || peer.attemptId != attemptId ||
            peer.identityCharacteristic !== characteristic || status != BluetoothGatt.GATT_SUCCESS
        ) return invalidatePeer(address, peer)

        val session = peer.handshakeSession ?: return invalidatePeer(address, peer)
        val now = SystemClock.elapsedRealtime()
        if (session.expireIfTimedOut(now)) return invalidatePeer(address, peer)
        when (peer.handshakeStage) {
            ClientHandshakeStage.NOT_STARTED -> {
                val remote = runCatching { BleIdentityHandshakeV2.decodeHello(value) }
                    .getOrNull() ?: return invalidatePeer(address, peer)
                if (!session.acceptPeerHello(value, now)) return invalidatePeer(address, peer)
                peer.observedIdentityHello = remote
                peer.localHandshakeProof = session.createLocalProof(
                    identityStore::signWithDeviceKey, now
                ) ?: return invalidatePeer(address, peer)
                peer.handshakeStage = ClientHandshakeStage.CLIENT_HELLO_PENDING
                writeIdentityControl(address, peer, BleIdentityHandshakeV2.encodeHello(session.localHello))
            }
            ClientHandshakeStage.WAITING_FOR_SERVER_PROOF -> {
                if (!session.acceptPeerProof(value, now)) return invalidatePeer(address, peer)
                peer.handshakeStage = ClientHandshakeStage.CLIENT_PROOF_PENDING
                val proof = peer.localHandshakeProof ?: return invalidatePeer(address, peer)
                writeIdentityControl(address, peer, proof)
            }
            else -> invalidatePeer(address, peer)
        }
    }

    private fun writeIdentityControl(address: String, peer: GattPeer, value: ByteArray) {
        val fragments = runCatching {
            BleIdentityFragmentCodec.fragment(value, peer.mtu, identityNonceRandom.nextInt(256))
        }.getOrNull() ?: return invalidatePeer(address, peer)
        peer.identityWriteFragments = fragments
        peer.identityWriteFragmentIndex = 0
        writeNextIdentityFragment(address, peer)
    }

    private fun writeNextIdentityFragment(address: String, peer: GattPeer) {
        val characteristic = peer.identityCharacteristic ?: return invalidatePeer(address, peer)
        val fragment = peer.identityWriteFragments.getOrNull(peer.identityWriteFragmentIndex)
            ?: return invalidatePeer(address, peer)
        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        characteristic.value = fragment
        if (!runCatching { peer.gatt.writeCharacteristic(characteristic) }.getOrDefault(false)) {
            invalidatePeer(address, peer)
        }
    }

    private fun processServerIdentityWrite(address: String, value: ByteArray): Int {
        if (value.size < 2) return BluetoothGatt.GATT_FAILURE
        val isFragment = (value[0].toInt() and 0xff) == 0x56 &&
            (value[1].toInt() and 0xff) == 0x49
        val completeValue = if (isFragment) {
            try {
                serverIdentityReassemblers.getOrPut(address) { BleIdentityFragmentReassembler() }
                    .also { serverIdentityFragmentStartedAt.putIfAbsent(address, SystemClock.elapsedRealtime()) }
                    .accept(value) ?: return BluetoothGatt.GATT_SUCCESS
            } catch (_: IllegalArgumentException) {
                serverIdentityReassemblers.remove(address)?.clear()
                serverIdentityFragmentStartedAt.remove(address)
                return BluetoothGatt.GATT_FAILURE
            }
        } else value
        if (completeValue.size < 5) return BluetoothGatt.GATT_FAILURE
        val magic = java.nio.ByteBuffer.wrap(completeValue, 0, 4).int
        val now = SystemClock.elapsedRealtime()
        return when (magic) {
            IDENTITY_HELLO_MAGIC -> {
                if (serverHandshakeSessions.containsKey(address)) return BluetoothGatt.GATT_FAILURE
                // The responder must sign the exact hello already exposed to this
                // client; generating a second nonce here would change the transcript.
                val localHello = runCatching {
                    BleIdentityHandshakeV2.decodeHello(
                        serverIdentityHellos[address] ?: return BluetoothGatt.GATT_FAILURE
                    )
                }.getOrNull() ?: return BluetoothGatt.GATT_FAILURE
                val session = runCatching {
                    BleIdentityHandshakeSession(
                        localRole = BleHandshakeRole.RESPONDER,
                        localHello = localHello,
                        serviceUuid = SERVICE_UUID,
                        startedAtEpochMillis = now
                    )
                }.getOrNull() ?: return BluetoothGatt.GATT_FAILURE
                if (!session.acceptPeerHello(completeValue, now)) return BluetoothGatt.GATT_FAILURE
                val proof = session.createLocalProof(identityStore::signWithDeviceKey, now)
                    ?: return BluetoothGatt.GATT_FAILURE
                serverHandshakeSessions[address] = session
                serverHandshakeProofs[address] = proof
                serverHandshakeStartedAt[address] = now
                BluetoothGatt.GATT_SUCCESS
            }
            IDENTITY_PROOF_MAGIC -> {
                val session = serverHandshakeSessions[address]
                    ?: return BluetoothGatt.GATT_FAILURE
                if (!session.acceptPeerProof(completeValue, now) || !session.isAuthenticated) {
                    serverHandshakeSessions.remove(address)
                    serverHandshakeProofs.remove(address)
                    serverHandshakeStartedAt.remove(address)
                    return BluetoothGatt.GATT_FAILURE
                }
                serverAuthenticatedPeers.add(address)
                serverHandshakeStartedAt.remove(address)
                serverIdentityReassemblers.remove(address)?.clear()
                serverIdentityFragmentStartedAt.remove(address)
                updatePeerCount()
                BluetoothGatt.GATT_SUCCESS
            }
            else -> BluetoothGatt.GATT_FAILURE
        }
    }

    private fun createServerIdentityHello(): ByteArray {
        val publicKey = identityStore.getSigningPublicKeyEncoded()
        val fullNodeId = NodeIdentityFingerprint.fullNodeIdForPublicKey(publicKey)
        val nonce = ByteArray(BleIdentityHello.NONCE_BYTES).also(identityNonceRandom::nextBytes)
        return BleIdentityHandshakeV2.encodeHello(
            BleIdentityHello(fullNodeId, publicKey, nonce)
        )
    }

    private fun createGattService(): BluetoothGattService {
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val packetCharacteristic = BluetoothGattCharacteristic(
            PACKET_CHARACTERISTIC_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val identityCharacteristic = BluetoothGattCharacteristic(
            IDENTITY_CHARACTERISTIC_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        service.addCharacteristic(packetCharacteristic)
        service.addCharacteristic(identityCharacteristic)
        return service
    }

    private fun startScanning() {
        val activeScanner = requireNotNull(scanner)
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()

        val settingsBuilder = ScanSettings.Builder()
            .setScanMode(scanMode.toAndroidScanMode())

        scanUsesExtendedPhy = capabilities?.extendedAdvertisingSupported == true
        if (scanUsesExtendedPhy && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settingsBuilder
                .setLegacy(false)
                .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        }

        try {
            activeScanner.startScan(listOf(filter), settingsBuilder.build(), scanCallback)
        } catch (exception: IllegalArgumentException) {
            if (!scanUsesExtendedPhy) throw exception
            scanUsesExtendedPhy = false
            activeScanner.startScan(
                listOf(filter),
                ScanSettings.Builder().setScanMode(scanMode.toAndroidScanMode()).build(),
                scanCallback
            )
        }
    }

    private fun startLegacyScanning() {
        scanUsesExtendedPhy = false
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        requireNotNull(scanner).startScan(
            listOf(filter),
            ScanSettings.Builder().setScanMode(scanMode.toAndroidScanMode()).build(),
            scanCallback
        )
    }

    private fun scheduleScanRecovery() {
        mutableState.value = TransportStatus.DEGRADED
        synchronized(scanRecoveryLock) {
            if (!running || scanRecoveryJob?.isActive == true) return
            val generation = ++scanRecoveryGeneration
            val recoveryJob = peerExpiryScope.launch(start = CoroutineStart.LAZY) {
                var retryDelayMs = SCAN_RETRY_INITIAL_DELAY_MS
                try {
                    while (running && isActive && isCurrentScanRecovery(generation)) {
                        delay(retryDelayMs)
                        if (!running || !isActive || !isCurrentScanRecovery(generation)) break
                        try {
                            runCatching { scanner?.stopScan(scanCallback) }
                            startScanning()
                            if (running && isCurrentScanRecovery(generation)) {
                                updateTransportStatusFromPeers()
                            }
                            break
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            retryDelayMs =
                                (retryDelayMs * 2).coerceAtMost(SCAN_RETRY_MAX_DELAY_MS)
                        }
                    }
                } finally {
                    val currentJob = currentCoroutineContext()[Job]
                    synchronized(scanRecoveryLock) {
                        if (scanRecoveryGeneration == generation && scanRecoveryJob === currentJob) {
                            scanRecoveryJob = null
                        }
                    }
                }
            }
            scanRecoveryJob = recoveryJob
            recoveryJob.start()
        }
    }

    private fun isCurrentScanRecovery(generation: Long): Boolean =
        synchronized(scanRecoveryLock) {
            scanRecoveryGeneration == generation
        }

    private fun restartScanning() {
        synchronized(scanRecoveryLock) {
            scanRecoveryGeneration += 1
            scanRecoveryJob?.cancel()
            scanRecoveryJob = null
        }
        runCatching { scanner?.stopScan(scanCallback) }
        if (running) {
            runCatching { startScanning() }
                .onFailure { scheduleScanRecovery() }
        }
    }

    private fun BleScanMode.toAndroidScanMode(): Int = when (this) {
        BleScanMode.LOW_LATENCY -> ScanSettings.SCAN_MODE_LOW_LATENCY
        BleScanMode.BALANCED -> ScanSettings.SCAN_MODE_BALANCED
        BleScanMode.ECONOMY -> ScanSettings.SCAN_MODE_LOW_POWER
    }

    private fun startAdvertising() {
        val activeAdvertiser = requireNotNull(advertiser)
        val availableCapabilities = requireNotNull(capabilities)
        val strategy = availableCapabilities.advertisingStrategy(radioMode)

        if (strategy == BleAdvertisementStrategy.LEGACY) {
            startLegacyAdvertising()
            return
        }

        val coded = strategy == BleAdvertisementStrategy.CODED_EXTENDED
        val interval = if (radioMode == BleRadioMode.TURBO) {
            AdvertisingSetParameters.INTERVAL_LOW
        } else {
            AdvertisingSetParameters.INTERVAL_MEDIUM
        }

        val parameters = AdvertisingSetParameters.Builder()
            .setLegacyMode(false)
            .setConnectable(true)
            .setScannable(false)
            .setInterval(interval)
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
            .setPrimaryPhy(if (coded) BluetoothDevice.PHY_LE_CODED else BluetoothDevice.PHY_LE_1M)
            .setSecondaryPhy(if (coded) BluetoothDevice.PHY_LE_CODED else BluetoothDevice.PHY_LE_1M)
            .build()

        try {
            activeAdvertiser.startAdvertisingSet(
                parameters,
                buildExtendedAdvertisingData(),
                null,
                null,
                null,
                advertisingSetCallback
            )
        } catch (exception: Exception) {
            startLegacyAdvertising()
        }
    }

    private fun startLegacyAdvertising() {
        val activeAdvertiser = requireNotNull(advertiser)
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(
                if (radioMode == BleRadioMode.TURBO) {
                    AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                } else {
                    AdvertiseSettings.ADVERTISE_MODE_BALANCED
                }
            )
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()

        activeAdvertiser.startAdvertising(
            settings,
            buildLegacyAdvertisingData(),
            buildLegacyScanResponse(),
            legacyAdvertiseCallback
        )
    }

    private fun buildExtendedAdvertisingData(): AdvertiseData =
        AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .addServiceData(ParcelUuid(SERVICE_UUID), beaconPayload(includeOptionalSosData = true))
            .build()

    private fun buildLegacyAdvertisingData(): AdvertiseData =
        AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()

    private fun buildLegacyScanResponse(): AdvertiseData =
        AdvertiseData.Builder()
            .addServiceData(ParcelUuid(SERVICE_UUID), beaconPayload(includeOptionalSosData = false))
            .build()

    private fun beaconPayload(includeOptionalSosData: Boolean): ByteArray {
        val flags = if (sosActive) SOS_FLAG else 0
        val nodeBytes = nodeId.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val prefix = byteArrayOf(flags.toByte()) + nodeBytes
        return if (includeOptionalSosData && sosActive) prefix + currentBeaconData else prefix
    }

    private fun stopAdvertising() {
        runCatching { advertiser?.stopAdvertisingSet(advertisingSetCallback) }
        runCatching { advertiser?.stopAdvertising(legacyAdvertiseCallback) }
        advertisingSet = null
    }

    private fun stopRadioResources() {
        runCatching { scanner?.stopScan(scanCallback) }
        stopAdvertising()
        runCatching { gattServer?.clearServices() }
        runCatching { gattServer?.close() }
        gattServer = null
        scanner = null
        advertiser = null
    }

    private val advertisingSetCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(
            advertisingSet: AdvertisingSet?,
            txPower: Int,
            status: Int
        ) {
            if (status == ADVERTISE_SUCCESS) {
                this@BleMeshTransport.advertisingSet = advertisingSet
            } else if (running) {
                // The controller rejected an extended/Coded request: use safe legacy advertising.
                startLegacyAdvertising()
            }
        }
    }

    private val legacyAdvertiseCallback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            mutableState.value = TransportStatus.DEGRADED
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            if (device.address == adapter?.address) return

            recordDiscoveredPeer(result)
            discoveredAddresses.add(device.address)
            val serviceData = result.scanRecord?.getServiceData(ParcelUuid(SERVICE_UUID))
            if (serviceData != null && serviceData.isNotEmpty() &&
                (serviceData[0].toInt() and SOS_FLAG) != 0
            ) {
                sosBeaconLastSeen[device.address] = System.currentTimeMillis()
                mutableSosBeaconAddresses.value =
                    mutableSosBeaconAddresses.value + device.address
            } else {
                sosBeaconLastSeen.remove(device.address)
                mutableSosBeaconAddresses.value =
                    mutableSosBeaconAddresses.value - device.address
            }
            if (discoveredAddresses.size > MAX_DISCOVERED_ADDRESSES) {
                discoveredAddresses.clear()
                discoveredAddresses.add(device.address)
            }
            connectToDevice(device)
        }

        override fun onScanFailed(errorCode: Int) {
            mutableDiagnosticMessage.value = when (errorCode) {
                ScanCallback.SCAN_FAILED_ALREADY_STARTED ->
                    "BLE: сканирование уже запущено (код $errorCode)"
                ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED ->
                    "BLE: Android не зарегистрировал сканер; проверьте Bluetooth и разрешения (код $errorCode)"
                ScanCallback.SCAN_FAILED_INTERNAL_ERROR ->
                    "BLE: внутренняя ошибка сканера Android (код $errorCode)"
                ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED ->
                    "BLE: контроллер не поддерживает запрошенный режим сканирования (код $errorCode)"
                else -> "BLE: сканирование остановлено с ошибкой Android (код $errorCode)"
            }
            if (scanUsesExtendedPhy) {
                // Some controllers advertise extended support but reject a particular scan configuration.
                scanUsesExtendedPhy = false
                runCatching {
                    scanner?.stopScan(this)
                    startLegacyScanning()
                }.onFailure {
                    mutableDiagnosticMessage.value =
                        "BLE: не удалось перейти на обычное сканирование: ${it.message ?: it.javaClass.simpleName}"
                    scheduleScanRecovery()
                }
            } else {
                scheduleScanRecovery()
            }
        }
    }

    private fun startPeerExpiryLoop() {
        if (peerExpiryJob?.isActive == true) return
        peerExpiryJob = peerExpiryScope.launch {
            while (isActive && running) {
                delay(PEER_EXPIRY_INTERVAL_MS)
                expireDiscoveredPeers(System.currentTimeMillis())
            }
        }
    }

    private fun expireDiscoveredPeers(nowEpochMillis: Long) {
        val monotonicNow = SystemClock.elapsedRealtime()
        serverIdentityFragmentStartedAt.entries.toList().forEach { (address, startedAt) ->
            if (monotonicNow < startedAt ||
                monotonicNow - startedAt > BleIdentityHandshakeSession.DEFAULT_TIMEOUT_MILLIS
            ) {
                serverIdentityFragmentStartedAt.remove(address, startedAt)
                serverIdentityReassemblers.remove(address)?.clear()
                runCatching { gattServer?.cancelConnection(adapter?.getRemoteDevice(address)) }
            }
        }
        serverHandshakeStartedAt.entries.toList().forEach { (address, startedAt) ->
            if (monotonicNow < startedAt ||
                monotonicNow - startedAt > BleIdentityHandshakeSession.DEFAULT_TIMEOUT_MILLIS
            ) {
                serverHandshakeStartedAt.remove(address, startedAt)
                serverIdentityReassemblers.remove(address)?.clear()
                serverIdentityFragmentStartedAt.remove(address)
                serverHandshakeSessions.remove(address)
                serverHandshakeProofs.remove(address)
                serverIdentityHellos.remove(address)
                serverAuthenticatedPeers.remove(address)
                runCatching { gattServer?.cancelConnection(adapter?.getRemoteDevice(address)) }
            }
        }
        val current = mutableNearbyPeers.value
        val fresh = BlePeerFreshness.retainFresh(
            peers = current,
            nowEpochMillis = nowEpochMillis,
            maxAgeMillis = PEER_STALE_AFTER_MS
        ).take(MAX_VISIBLE_PEERS)
        if (fresh.size != current.size) {
            mutableNearbyPeers.value = fresh
        }
        val freshSosAddresses = BleSosBeaconFreshness.retainFresh(
            lastSeenByAddress = sosBeaconLastSeen,
            nowEpochMillis = nowEpochMillis,
            maxAgeMillis = PEER_STALE_AFTER_MS
        )
        sosBeaconLastSeen.keys.retainAll(freshSosAddresses)
        if (mutableSosBeaconAddresses.value != freshSosAddresses) {
            mutableSosBeaconAddresses.value = freshSosAddresses
        }
    }

    private fun recordDiscoveredPeer(result: ScanResult) {
        val serviceData = result.scanRecord?.getServiceData(ParcelUuid(SERVICE_UUID)) ?: return
        if (serviceData.size < NODE_ID_BYTES + 1) return

        val advertisedNodeId = serviceData.copyOfRange(1, NODE_ID_BYTES + 1)
            .joinToString(separator = "") { byte ->
                "%02x".format(byte.toInt() and 0xff)
            }
        if (advertisedNodeId.equals(nodeId, ignoreCase = true)) return

        val now = System.currentTimeMillis()
        val previous = mutableNearbyPeers.value.associateBy { it.nodeId }.toMutableMap()
        previous[advertisedNodeId] = BleDiscoveredPeer(
            nodeId = advertisedNodeId,
            rssiDbm = result.rssi.coerceIn(-127, 20),
            sosBeaconActive = (serviceData[0].toInt() and SOS_FLAG) != 0,
            lastSeenEpochMillis = now
        )
        mutableNearbyPeers.value = BlePeerFreshness.retainFresh(
            peers = previous.values,
            nowEpochMillis = now,
            maxAgeMillis = PEER_STALE_AFTER_MS
        ).take(MAX_VISIBLE_PEERS)
    }

    private fun connectToDevice(device: BluetoothDevice) {
        if (!reconnectBackoff.canAttempt(device.address, SystemClock.elapsedRealtime())) return
        val attemptId = synchronized(connectionReservationLock) {
            if (!running ||
                connectedGattPeers.containsKey(device.address) ||
                connectedGattPeers.size + connectingAddresses.size >= MAX_GATT_PEERS ||
                !connectingAddresses.add(device.address)
            ) {
                null
            } else {
                connectionAttempts.begin(device.address)
            }
        } ?: return
        try {
            val gatt = device.connectGatt(
                appContext,
                false,
                createGattCallback(device.address, attemptId),
                BluetoothDevice.TRANSPORT_LE
            )
            if (gatt == null) {
                reconnectBackoff.recordFailure(device.address, SystemClock.elapsedRealtime())
                releaseConnectionReservation(device.address, attemptId, finishAttempt = true)
                return
            }
            // A callback can run before connectGatt() returns. A synchronous
            // disconnect invalidates the attempt before this handle is registered.
            if (!running || !connectionAttempts.isCurrent(device.address, attemptId)) {
                releaseConnectionReservation(device.address, attemptId, finishAttempt = true)
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
                return
            }
            val peer = GattPeer(gatt, attemptId)
            val registeredPeer = connectedGattPeers.putIfAbsent(device.address, peer) ?: peer
            if (registeredPeer.gatt !== gatt) {
                releaseConnectionReservation(device.address, attemptId, finishAttempt = true)
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
                return
            }
            if (!running || !connectionAttempts.isCurrent(device.address, attemptId)) {
                if (connectedGattPeers.remove(device.address, registeredPeer)) {
                    releaseConnectionReservation(device.address, attemptId, finishAttempt = true)
                }
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
                updatePeerCount()
                return
            }
            registeredPeer.connectionTimeoutJob?.cancel()
            registeredPeer.connectionTimeoutJob = peerExpiryScope.launch {
                delay(GATT_AUTHENTICATION_TIMEOUT_MS)
                if (running && connectedGattPeers[device.address] === registeredPeer &&
                    !registeredPeer.authenticated
                ) {
                    invalidatePeer(
                        device.address,
                        registeredPeer,
                        "BLE: не удалось завершить GATT-соединение и проверку идентичности за отведённое время"
                    )
                }
            }
            updatePeerCount()
        } catch (_: Exception) {
            reconnectBackoff.recordFailure(device.address, SystemClock.elapsedRealtime())
            releaseConnectionReservation(device.address, attemptId, finishAttempt = true)
        }
    }

    private fun releaseConnectionReservation(
        address: String,
        attemptId: Long,
        finishAttempt: Boolean
    ): Boolean = synchronized(connectionReservationLock) {
        if (!connectionAttempts.isCurrent(address, attemptId)) return@synchronized false
        if (finishAttempt && !connectionAttempts.finish(address, attemptId)) {
            return@synchronized false
        }
        connectingAddresses.remove(address)
        true
    }

    private fun createGattCallback(address: String, attemptId: Long) = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            // Callbacks from a retired attempt must never mutate the current peer.
            if (!connectionAttempts.isCurrent(address, attemptId)) {
                runCatching { gatt.close() }
                return
            }
            if (!running) {
                val peer = connectedGattPeers[address]
                if (peer?.gatt === gatt) {
                    connectedGattPeers.remove(address, peer)
                    peer.connectionTimeoutJob?.cancel()
                    peer.connectionTimeoutJob = null
                    peer.pendingWrite?.complete(false)
                }
                releaseConnectionReservation(address, attemptId, finishAttempt = true)
                runCatching { gatt.close() }
                updatePeerCount()
                return
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                reconnectBackoff.recordFailure(address, SystemClock.elapsedRealtime())
                mutableDiagnosticMessage.value =
                    "BLE: GATT-соединение завершилось с ошибкой Android (код $status)"
                val peer = connectedGattPeers[address]
                if (peer?.gatt === gatt && peer.attemptId == attemptId) {
                    connectedGattPeers.remove(address, peer)
                    peer.connectionTimeoutJob?.cancel()
                    peer.connectionTimeoutJob = null
                    peer.pendingWrite?.complete(false)
                }
                releaseConnectionReservation(address, attemptId, finishAttempt = true)
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
                updatePeerCount()
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                val peer = connectedGattPeers[address] ?: GattPeer(gatt, attemptId).also {
                    connectedGattPeers[address] = it
                }
                if (peer.gatt !== gatt || peer.attemptId != attemptId) {
                    runCatching { gatt.disconnect() }
                    runCatching { gatt.close() }
                    return
                }
                releaseConnectionReservation(address, attemptId, finishAttempt = false)
                val mtuRequestStarted = runCatching { gatt.requestMtu(REQUESTED_MTU) }
                    .getOrDefault(false)
                if (!mtuRequestStarted) {
                    // GATT allows only one outstanding client operation. Start service
                    // discovery now only when MTU negotiation could not be queued.
                    startServiceDiscovery(peer)
                } else {
                    // Some Android stacks accept requestMtu() but never deliver
                    // onMtuChanged(). Do not leave this peer stuck before service discovery.
                    peer.serviceDiscoveryFallbackJob?.cancel()
                    peer.serviceDiscoveryFallbackJob = peerExpiryScope.launch {
                        delay(MTU_DISCOVERY_FALLBACK_TIMEOUT_MS)
                        if (running && connectedGattPeers[address] === peer) {
                            mutableDiagnosticMessage.value =
                                "BLE: Android не ответил на запрос MTU; продолжаем обнаружение сервисов с MTU по умолчанию"
                            startServiceDiscovery(peer)
                        }
                    }
                }
                if (capabilities?.codedPhySupported == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching {
                        gatt.setPreferredPhy(
                            BluetoothDevice.PHY_LE_CODED,
                            BluetoothDevice.PHY_LE_CODED,
                            BluetoothDevice.PHY_OPTION_S8
                        )
                    }
                }
                updatePeerCount()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                reconnectBackoff.recordFailure(address, SystemClock.elapsedRealtime())
                val peer = connectedGattPeers[address]
                if (peer?.gatt === gatt && peer.attemptId == attemptId) {
                    connectedGattPeers.remove(address, peer)
                    peer.connectionTimeoutJob?.cancel()
                    peer.connectionTimeoutJob = null
                    peer.pendingWrite?.complete(false)
                }
                releaseConnectionReservation(address, attemptId, finishAttempt = true)
                runCatching { gatt.close() }
                updatePeerCount()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!connectionAttempts.isCurrent(address, attemptId)) return
            val peer = connectedGattPeers[address] ?: return
            if (peer.gatt !== gatt || peer.attemptId != attemptId) return
            val service = if (status == BluetoothGatt.GATT_SUCCESS) {
                gatt.getService(SERVICE_UUID)
            } else {
                null
            }
            val characteristic = service?.getCharacteristic(PACKET_CHARACTERISTIC_UUID)
            val identityCharacteristic = service?.getCharacteristic(IDENTITY_CHARACTERISTIC_UUID)
            if (characteristic == null || identityCharacteristic == null) {
                mutableDiagnosticMessage.value = if (status == BluetoothGatt.GATT_SUCCESS) {
                    "BLE: удалённое устройство не предоставляет обязательные VolnaMesh GATT packet/identity characteristics"
                } else {
                    "BLE: Android не смог обнаружить GATT-сервисы (код $status)"
                }
                connectedGattPeers.remove(address, peer)
                reconnectBackoff.recordFailure(address, SystemClock.elapsedRealtime())
                releaseConnectionReservation(address, attemptId, finishAttempt = true)
                peer.handshakeTimeoutJob?.cancel()
                peer.handshakeTimeoutJob = null
                peer.connectionTimeoutJob?.cancel()
                peer.connectionTimeoutJob = null
                peer.serviceDiscoveryFallbackJob?.cancel()
                peer.serviceDiscoveryFallbackJob = null
                peer.pendingWrite?.complete(false)
                peer.pendingWrite = null
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
                updatePeerCount()
                return
            }
            peer.characteristic = characteristic
            peer.identityCharacteristic = identityCharacteristic
            if (identityCharacteristic != null) startClientIdentityHandshake(address, attemptId, peer)
            updatePeerCount()
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            val value = characteristic.value?.copyOf() ?: return
            handleClientIdentityRead(address, attemptId, gatt, characteristic, value, status)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            handleClientIdentityRead(address, attemptId, gatt, characteristic, value, status)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!connectionAttempts.isCurrent(address, attemptId)) return
            val peer = connectedGattPeers[address] ?: return
            if (peer.gatt !== gatt || peer.attemptId != attemptId) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                peer.mtu = mtu
            } else {
                mutableDiagnosticMessage.value =
                    "BLE: согласование MTU не удалось (код Android $status); продолжаем с MTU по умолчанию"
            }
            // Do not race discoverServices() against requestMtu(): Android GATT clients
            // generally serialize these operations and may reject the second one.
            startServiceDiscovery(peer)
        }

        override fun onPhyUpdate(
            gatt: BluetoothGatt,
            txPhy: Int,
            rxPhy: Int,
            status: Int
        ) {
            if (status != BluetoothGatt.GATT_SUCCESS ||
                !connectionAttempts.isCurrent(address, attemptId)
            ) return
            val peer = connectedGattPeers[address] ?: return
            if (peer.gatt !== gatt || peer.attemptId != attemptId) return
            mutableActualPhy.value = "${phyName(txPhy)} / ${phyName(rxPhy)}"
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (!connectionAttempts.isCurrent(address, attemptId)) return
            val peer = connectedGattPeers[address]
                ?.takeIf { it.gatt === gatt && it.attemptId == attemptId } ?: return
            if (characteristic.uuid == IDENTITY_CHARACTERISTIC_UUID) {
                if (status != BluetoothGatt.GATT_SUCCESS) return invalidatePeer(address, peer)
                peer.identityWriteFragmentIndex += 1
                if (peer.identityWriteFragmentIndex < peer.identityWriteFragments.size) {
                    writeNextIdentityFragment(address, peer)
                    return
                }
                peer.identityWriteFragments = emptyList()
                peer.identityWriteFragmentIndex = 0
                when (peer.handshakeStage) {
                    ClientHandshakeStage.CLIENT_HELLO_PENDING -> {
                        peer.handshakeStage = ClientHandshakeStage.WAITING_FOR_SERVER_PROOF
                        val identity = peer.identityCharacteristic ?: return invalidatePeer(address, peer)
                        if (!runCatching { gatt.readCharacteristic(identity) }.getOrDefault(false)) {
                            invalidatePeer(address, peer)
                        }
                    }
                    ClientHandshakeStage.CLIENT_PROOF_PENDING -> {
                        if (peer.handshakeSession?.isAuthenticated != true) {
                            invalidatePeer(address, peer)
                        } else {
                            peer.authenticated = true
                            peer.connectionTimeoutJob?.cancel()
                            peer.connectionTimeoutJob = null
                            reconnectBackoff.recordSuccess(address)
                            peer.handshakeStage = ClientHandshakeStage.COMPLETE
                            peer.handshakeTimeoutJob?.cancel()
                            peer.handshakeTimeoutJob = null
                            updatePeerCount()
                        }
                    }
                    else -> invalidatePeer(address, peer)
                }
            } else if (characteristic.uuid == PACKET_CHARACTERISTIC_UUID) {
                peer.pendingWrite?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }
    }

    private fun acceptObservedIdentityHello(
        address: String,
        attemptId: Long,
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int
    ) {
        if (!connectionAttempts.isCurrent(address, attemptId)) return
        val peer = connectedGattPeers[address] ?: return
        if (peer.gatt !== gatt || peer.attemptId != attemptId ||
            peer.identityCharacteristic !== characteristic
        ) return
        val hello = if (status == BluetoothGatt.GATT_SUCCESS) {
            runCatching { BleIdentityHandshakeV2.decodeHello(value) }.getOrNull()
        } else {
            null
        }
        if (hello == null || !BleIdentityHandshakeV2.verifyHello(hello) ||
            hello.fullNodeId == NodeIdentityFingerprint.fullNodeIdForPublicKey(
                identityStore.getSigningPublicKeyEncoded()
            )
        ) {
            // A malformed or self-claimed identity is not accepted. The legacy packet
            // path remains separately marked as unauthenticated until mutual proof is added.
            invalidatePeer(address, peer)
            return
        }
        peer.observedIdentityHello = hello
    }

    private fun phyName(phy: Int): String = when (phy) {
        BluetoothDevice.PHY_LE_CODED -> "Coded"
        BluetoothDevice.PHY_LE_2M -> "2M"
        BluetoothDevice.PHY_LE_1M -> "1M"
        else -> "?"
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(
            device: BluetoothDevice,
            status: Int,
            newState: Int
        ) {
            if (!running) {
                serverPeers.remove(device.address)
                serverIdentityHellos.remove(device.address)
                serverHandshakeSessions.remove(device.address)
                serverHandshakeProofs.remove(device.address)
                serverAuthenticatedPeers.remove(device.address)
                serverHandshakeStartedAt.remove(device.address)
                serverIdentityReassemblers.remove(device.address)?.clear()
                serverIdentityFragmentStartedAt.remove(device.address)
                reassembler.removePeer(device.address)
                updatePeerCount()
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                serverPeers.add(device.address)
                mutableDiagnosticMessage.value = null
                runCatching { createServerIdentityHello() }
                    .onSuccess { serverIdentityHellos[device.address] = it }
                    .onFailure {
                        serverIdentityHellos.remove(device.address)
                        runCatching { gattServer?.cancelConnection(device) }
                    }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    mutableDiagnosticMessage.value =
                        "BLE: GATT-серверное соединение закрыто с ошибкой Android (код $status)"
                }
                serverPeers.remove(device.address)
                serverIdentityHellos.remove(device.address)
                serverHandshakeSessions.remove(device.address)
                serverHandshakeProofs.remove(device.address)
                serverAuthenticatedPeers.remove(device.address)
                serverHandshakeStartedAt.remove(device.address)
                serverIdentityReassemblers.remove(device.address)?.clear()
                serverIdentityFragmentStartedAt.remove(device.address)
                reassembler.removePeer(device.address)
            }
            updatePeerCount()
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            val fullValue = if (running &&
                characteristic.uuid == IDENTITY_CHARACTERISTIC_UUID
            ) {
                serverHandshakeProofs[device.address] ?: serverIdentityHellos[device.address]
            } else {
                null
            }
            val validOffset = fullValue != null && offset in 0..fullValue.size
            // Android's GATT server API expects the complete characteristic value here;
            // the offset is supplied separately so the stack can perform Read Blob responses.
            val status = if (validOffset) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE
            if (status != BluetoothGatt.GATT_SUCCESS) {
                mutableDiagnosticMessage.value =
                    "BLE: сервер не смог предоставить данные идентичности для рукопожатия"
            }
            runCatching {
                gattServer?.sendResponse(device, requestId, status, offset, fullValue)
            }.onFailure {
                mutableDiagnosticMessage.value =
                    "BLE: Android не отправил GATT read response: ${it.message ?: it.javaClass.simpleName}"
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            val responseStatus = synchronized(inboundPacketLock) {
                if (!running || preparedWrite || offset != 0) {
                    BluetoothGatt.GATT_FAILURE
                } else if (characteristic.uuid == IDENTITY_CHARACTERISTIC_UUID) {
                    processServerIdentityWrite(device.address, value)
                } else if (characteristic.uuid != PACKET_CHARACTERISTIC_UUID ||
                    !serverAuthenticatedPeers.contains(device.address)
                ) {
                    BluetoothGatt.GATT_FAILURE
                } else {
                    var status = BluetoothGatt.GATT_SUCCESS
                    val packet = runCatching {
                        val fragment = BlePacketFragmentCodec.decode(value)
                        reassembler.accept(device.address, fragment)
                    }.getOrElse {
                        status = BluetoothGatt.GATT_FAILURE
                        null
                    }
                    if (packet != null && !mutableIncoming.tryEmit(packet)) {
                        status = BluetoothGatt.GATT_FAILURE
                    }
                    status
                }
            }

            if (responseStatus != BluetoothGatt.GATT_SUCCESS &&
                characteristic.uuid == IDENTITY_CHARACTERISTIC_UUID
            ) {
                mutableDiagnosticMessage.value =
                    "BLE: сервер отклонил сообщение рукопожатия; проверьте совместимость версий и криптографическую проверку пира"
            }
            if (responseNeeded) {
                runCatching {
                    gattServer?.sendResponse(
                        device,
                        requestId,
                        responseStatus,
                        offset,
                        null
                    )
                }
            }
        }
    }

    private fun invalidatePeer(
        address: String,
        peer: GattPeer,
        reason: String = "BLE: проверка идентичности Mesh-пира не завершилась"
    ) {
        if (!connectedGattPeers.remove(address, peer)) return
        reconnectBackoff.recordFailure(address, SystemClock.elapsedRealtime())
        mutableDiagnosticMessage.value = reason
        releaseConnectionReservation(address, peer.attemptId, finishAttempt = true)
        peer.handshakeTimeoutJob?.cancel()
        peer.handshakeTimeoutJob = null
        peer.connectionTimeoutJob?.cancel()
        peer.connectionTimeoutJob = null
        peer.pendingWrite?.complete(false)
        peer.pendingWrite = null
        runCatching { peer.gatt.disconnect() }
        runCatching { peer.gatt.close() }
        updatePeerCount()
    }

    private fun updatePeerCount() {
        val clientPeers = connectedGattPeers.values.count { it.authenticated }
        val authenticatedServerPeers = serverPeers.count { serverAuthenticatedPeers.contains(it) }
        mutablePeerCount.value = (authenticatedServerPeers + clientPeers).coerceAtMost(MAX_GATT_PEERS * 2)
        updateTransportStatusFromPeers()
    }

    private fun updateTransportStatusFromPeers() {
        if (!running) return
        mutableState.value = if (mutablePeerCount.value > 0) {
            TransportStatus.CONNECTED
        } else {
            // Advertising/scanning means the radio is active, not that a Mesh link exists.
            TransportStatus.DEGRADED
        }
    }

    private fun closeGattPeers() {
        connectedGattPeers.values.forEach { peer ->
            peer.handshakeTimeoutJob?.cancel()
            peer.connectionTimeoutJob?.cancel()
            peer.pendingWrite?.complete(false)
            runCatching { peer.gatt.close() }
        }
        connectedGattPeers.clear()
    }

    private fun stopUnusedResources() {
        if (!running) closeGattPeers()
    }

    companion object {
        private const val IDENTITY_HELLO_MAGIC = 0x564D4832 // VMH2
        private const val IDENTITY_PROOF_MAGIC = 0x564D5032 // VMP2
        val SERVICE_UUID: UUID = UUID.fromString("c6c4a1e0-5e0b-4c5a-9b91-2e3b2c7e4101")
        val PACKET_CHARACTERISTIC_UUID: UUID =
            UUID.fromString("c6c4a1e1-5e0b-4c5a-9b91-2e3b2c7e4101")
        val IDENTITY_CHARACTERISTIC_UUID: UUID =
            UUID.fromString("c6c4a1e2-5e0b-4c5a-9b91-2e3b2c7e4101")

        private const val NODE_ID_BYTES = 8
        private const val PEER_STALE_AFTER_MS = 30_000L
        private const val GATT_AUTHENTICATION_TIMEOUT_MS = 25_000L
        private const val SCAN_RETRY_INITIAL_DELAY_MS = 1_000L
        private const val SCAN_RETRY_MAX_DELAY_MS = 15_000L
        private const val PEER_EXPIRY_INTERVAL_MS = 5_000L
        private const val MAX_VISIBLE_PEERS = 64
        private const val DEFAULT_ATT_MTU = 23
        private const val REQUESTED_MTU = 512
        private const val MAX_GATT_PEERS = 8
        private const val MAX_DISCOVERED_ADDRESSES = 128
        private const val MAX_SOS_BEACON_PAYLOAD_BYTES = 64
        private const val SOS_FLAG = 0x01
        private const val GATT_WRITE_TIMEOUT_MS = 3_000L
        private const val MTU_DISCOVERY_FALLBACK_TIMEOUT_MS = 2_000L
        private const val INCOMING_PACKET_CAPACITY = 64
    }
}
