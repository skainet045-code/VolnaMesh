package com.volnamesh.app.data.transport.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.PacketFragmenter
import com.volnamesh.app.domain.mesh.PacketReassembler
import com.volnamesh.app.domain.mesh.transport.MeshTransport
import com.volnamesh.app.domain.mesh.transport.TransportConnectionState
import com.volnamesh.app.domain.mesh.transport.TransportId
import com.volnamesh.app.domain.mesh.transport.TransportStatus
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * BLE GATT mesh transport. Each node advertises and scans concurrently.
 * Long Range is requested only when Coded PHY and Extended Advertising are both supported.
 * TX_POWER_HIGH is a request, never a guaranteed range or radiated power.
 */
@SuppressLint("MissingPermission")
class BleMeshTransport(
    context: Context,
    private val serviceUuid: UUID = DEFAULT_SERVICE_UUID
) : MeshTransport {
    override val id: TransportId = TransportId.BLE

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter = manager?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(TransportStatus())
    override val status = _status.asStateFlow()
    private val _incoming = MutableSharedFlow<MeshPacket>(extraBufferCapacity = 128)
    override val incoming: Flow<MeshPacket> = _incoming.asSharedFlow()
    private val reassembler = PacketReassembler()
    private val peers = ConcurrentHashMap<String, PeerConnection>()
    private val gattPeers = ConcurrentHashMap<BluetoothGatt, PeerConnection>()
    private val running = AtomicBoolean(false)

    private val parcelUuid = ParcelUuid(serviceUuid)
    private val characteristicUuid = UUID.nameUUIDFromBytes(
        "volnamesh/v1/gatt/mesh-packet".toByteArray(Charsets.UTF_8)
    )
    private var server: BluetoothGattServer? = null
    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var advertisingSet: AdvertisingSet? = null
    private var powerMode = BlePowerMode.BALANCED
    private var longRangeRequested = false
    private var sosBeaconActive = false
    @Volatile var actualAdvertisingTxPowerDbm: Int? = null
        private set

    private class PeerConnection(
        val gatt: BluetoothGatt,
        @Volatile var characteristic: BluetoothGattCharacteristic? = null,
        @Volatile var mtu: Int = 23
    ) {
        val writeMutex = Mutex()
        @Volatile var pendingWrite: CompletableDeferred<Int>? = null
    }

    fun isLongRangeSupported(): Boolean {
        val current = adapter ?: return false
        return current.isLeCodedPhySupported && current.isLeExtendedAdvertisingSupported
    }

    fun setLongRangeMode(enabled: Boolean) {
        longRangeRequested = enabled
        if (running.get()) restartAdvertising()
    }

    /** SOS advertisement contains a flag only; no location coordinates are broadcast. */
    fun setSosBeacon(active: Boolean) {
        sosBeaconActive = active
        if (running.get()) restartAdvertising()
    }

    fun setPowerMode(mode: BlePowerMode) {
        powerMode = mode
        if (running.get()) {
            restartScanning()
            restartAdvertising()
        }
    }

    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            check(adapter != null) { "Bluetooth is not available" }
            check(adapter.isEnabled) { "Bluetooth is turned off" }
            check(hasPermissions()) { "Bluetooth permissions have not been granted" }
            _status.value = TransportStatus(TransportConnectionState.STARTING)
            advertiser = adapter.bluetoothLeAdvertiser
            scanner = adapter.bluetoothLeScanner
            check(advertiser != null && scanner != null) { "BLE scanner/advertiser is unsupported" }
            server = manager?.openGattServer(appContext, serverCallback)
            check(server?.addService(createService()) == true) { "Unable to register GATT service" }
            startAdvertising()
            startScanning()
            updateStatus()
        } catch (error: Throwable) {
            _status.value = TransportStatus(
                TransportConnectionState.FAILED, peers.size, error.message ?: "BLE start failed"
            )
            running.set(false)
            cleanup()
            throw error
        }
    }

    override suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        stopScanning()
        stopAdvertising()
        peers.values.toList().forEach { connection ->
            runCatching { connection.gatt.disconnect() }
            runCatching { connection.gatt.close() }
        }
        peers.clear()
        gattPeers.clear()
        runCatching { server?.close() }
        server = null
        _status.value = TransportStatus(TransportConnectionState.STOPPED)
    }

    override suspend fun send(packet: MeshPacket): Result<Unit> = runCatching {
        check(running.get()) { "BLE transport is stopped" }
        check(hasPermissions()) { "Bluetooth permission was revoked" }
        val connections = peers.values.toList()
        check(connections.isNotEmpty()) { "No connected BLE peers" }
        val bytes = MeshPacketCodec.encode(packet)
        var delivered = 0
        val errors = mutableListOf<Throwable>()

        connections.forEach { connection ->
            try {
                val capacity = minOf(
                    BleFragmentCodec.MAX_FRAGMENT_PAYLOAD_BYTES,
                    connection.mtu - ATT_WRITE_OVERHEAD - BLE_FRAME_HEADER_BYTES
                )
                check(capacity > 0) {
                    "Negotiated BLE MTU ${connection.mtu} is too small; Wi-Fi Direct/RFCOMM fallback is required"
                }
                PacketFragmenter.fragment(bytes, capacity).forEach { fragment ->
                    writeFrame(connection, BleFragmentCodec.encode(fragment))
                }
                delivered++
            } catch (error: Throwable) {
                errors += error
                removePeer(connection.gatt)
            }
        }
        check(delivered > 0) { errors.firstOrNull()?.message ?: "BLE send failed" }
    }

    private fun createService() = BluetoothGattService(
        serviceUuid,
        BluetoothGattService.SERVICE_TYPE_PRIMARY
    ).apply {
        addCharacteristic(
            BluetoothGattCharacteristic(
                characteristicUuid,
                BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            )
        )
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            updateStatus()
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
            val accepted = characteristic.uuid == characteristicUuid &&
                !preparedWrite && offset == 0 && runCatching {
                    val fragment = BleFragmentCodec.decode(value)
                    reassembler.accept(fragment)?.let { packetBytes ->
                        val packet = MeshPacketCodec.decode(packetBytes)
                        _incoming.tryEmit(packet)
                    }
                }.isSuccess

            if (responseNeeded) {
                server?.sendResponse(
                    device,
                    requestId,
                    if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE,
                    0,
                    null
                )
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!running.get()) return
            val device = result.device
            if (device.address != adapter?.address && !peers.containsKey(device.address)) {
                connect(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _status.value = _status.value.copy(
                state = TransportConnectionState.DEGRADED,
                lastError = "BLE scan failed: $errorCode"
            )
        }
    }

    private val legacyAdvertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) = updateStatus()
        override fun onStartFailure(errorCode: Int) {
            _status.value = _status.value.copy(
                state = TransportConnectionState.DEGRADED,
                lastError = "Legacy BLE advertising failed: $errorCode"
            )
        }
    }

    private val extendedAdvertiseCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
            if (status == ADVERTISE_SUCCESS && set != null) {
                advertisingSet = set
                actualAdvertisingTxPowerDbm = txPower
                updateStatus()
            } else {
                advertisingSet = null
                startLegacyAdvertising()
            }
        }
    }

    private fun startAdvertising() {
        val current = advertiser ?: return
        if (longRangeRequested && isLongRangeSupported()) {
            val parameters = AdvertisingSetParameters.Builder()
                .setLegacyMode(false)
                .setConnectable(true)
                .setScannable(false)
                .setPrimaryPhy(BluetoothDevice.PHY_LE_CODED)
                .setSecondaryPhy(BluetoothDevice.PHY_LE_CODED)
                .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
                .setInterval(
                    if (powerMode == BlePowerMode.LOW_LATENCY) {
                        AdvertisingSetParameters.INTERVAL_LOW
                    } else {
                        AdvertisingSetParameters.INTERVAL_MEDIUM
                    }
                )
                .build()
            current.startAdvertisingSet(
                parameters, extendedData(), null, null, null, extendedAdvertiseCallback
            )
        } else {
            startLegacyAdvertising()
        }
    }

    private fun startLegacyAdvertising() {
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(
                if (powerMode == BlePowerMode.LOW_LATENCY) {
                    AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                } else {
                    AdvertiseSettings.ADVERTISE_MODE_BALANCED
                }
            )
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        advertiser?.startAdvertising(settings, legacyData(), legacyAdvertiseCallback)
    }

    private fun legacyData(): AdvertiseData {
        val builder = AdvertiseData.Builder().setIncludeDeviceName(false)
        if (sosBeaconActive) {
            builder.addServiceData(parcelUuid, byteArrayOf(PROTOCOL_VERSION, SOS_ACTIVE))
        } else {
            builder.addServiceUuid(parcelUuid)
        }
        return builder.build()
    }

    private fun extendedData(): AdvertiseData =
        AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(parcelUuid)
            .addServiceData(
                parcelUuid,
                byteArrayOf(PROTOCOL_VERSION, if (sosBeaconActive) SOS_ACTIVE else SOS_IDLE)
            )
            .build()

    private fun startScanning() {
        val settings = ScanSettings.Builder()
            .setScanMode(
                when (powerMode) {
                    BlePowerMode.LOW_LATENCY -> ScanSettings.SCAN_MODE_LOW_LATENCY
                    BlePowerMode.BALANCED -> ScanSettings.SCAN_MODE_BALANCED
                    BlePowerMode.ECO -> ScanSettings.SCAN_MODE_LOW_POWER
                }
            )
            .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        if (adapter?.isLeExtendedAdvertisingSupported == true) settings.setLegacy(false)

        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(parcelUuid).build(),
            ScanFilter.Builder()
                .setServiceData(parcelUuid, byteArrayOf(PROTOCOL_VERSION), byteArrayOf(0xFF.toByte()))
                .build()
        )
        scanner?.startScan(filters, settings.build(), scanCallback)
        updateStatus()
    }

    private fun restartScanning() {
        stopScanning()
        startScanning()
    }

    private fun restartAdvertising() {
        stopAdvertising()
        startAdvertising()
    }

    private fun stopScanning() {
        runCatching { scanner?.stopScan(scanCallback) }
    }

    private fun stopAdvertising() {
        runCatching { advertiser?.stopAdvertising(legacyAdvertiseCallback) }
        runCatching { advertiser?.stopAdvertisingSet(extendedAdvertiseCallback) }
        advertisingSet = null
    }

    private fun connect(device: BluetoothDevice) {
        if (!running.get() || !hasPermissions() || peers.containsKey(device.address)) return
        scope.launch {
            runCatching {
                val gatt = device.connectGatt(appContext, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
                    ?: error("Unable to create BLE GATT client")
                val connection = PeerConnection(gatt)
                peers[device.address] = connection
                gattPeers[gatt] = connection
                updateStatus()
            }.onFailure { error ->
                _status.value = _status.value.copy(
                    state = TransportConnectionState.DEGRADED,
                    lastError = error.message
                )
            }
        }
    }

    private val clientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                gatt.discoverServices()
                if (adapter?.isLeCodedPhySupported == true) {
                    runCatching {
                        gatt.setPreferredPhy(
                            BluetoothDevice.PHY_LE_CODED,
                            BluetoothDevice.PHY_LE_CODED,
                            BluetoothDevice.PHY_OPTION_S8
                        )
                    }
                }
                updateStatus()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                removePeer(gatt)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val connection = gattPeers[gatt] ?: return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                removePeer(gatt)
                return
            }
            connection.characteristic = gatt.getService(serviceUuid)
                ?.getCharacteristic(characteristicUuid)
            if (connection.characteristic == null) {
                removePeer(gatt)
                return
            }
            gatt.requestMtu(REQUESTED_MTU)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) gattPeers[gatt]?.mtu = mtu
            updateStatus()
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            gattPeers[gatt]?.pendingWrite?.complete(status)
        }

        override fun onPhyUpdate(gatt: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
            // Callback-reported PHY is authoritative; requesting Coded PHY does not guarantee it.
            if (status == BluetoothGatt.GATT_SUCCESS) updateStatus()
        }
    }

    private suspend fun writeFrame(connection: PeerConnection, bytes: ByteArray) {
        connection.writeMutex.withLock {
            val characteristic = connection.characteristic ?: error("BLE GATT is not ready")
            val completion = CompletableDeferred<Int>()
            connection.pendingWrite = completion
            val accepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                connection.gatt.writeCharacteristic(
                    characteristic,
                    bytes,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                characteristic.value = bytes
                connection.gatt.writeCharacteristic(characteristic)
            }
            check(accepted) { "BLE write could not be queued" }
            val result = try {
                withTimeout(WRITE_TIMEOUT_MS) { completion.await() }
            } finally {
                connection.pendingWrite = null
            }
            check(result == BluetoothGatt.GATT_SUCCESS) { "BLE write failed: $result" }
        }
    }

    private fun removePeer(gatt: BluetoothGatt) {
        val entry = peers.entries.firstOrNull { it.value.gatt == gatt } ?: return
        peers.remove(entry.key)
        val connection = gattPeers.remove(gatt)
        connection?.pendingWrite?.complete(BluetoothGatt.GATT_FAILURE)
        runCatching { gatt.close() }
        updateStatus()
    }

    private fun updateStatus() {
        if (!running.get()) return
        val current = _status.value
        _status.value = current.copy(
            state = if (peers.isNotEmpty()) TransportConnectionState.CONNECTED
                else TransportConnectionState.DISCOVERING,
            connectedPeers = peers.size
        )
    }

    private fun hasPermissions(): Boolean {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
        return required.all {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun cleanup() {
        stopScanning()
        stopAdvertising()
        peers.values.forEach { runCatching { it.gatt.close() } }
        peers.clear()
        gattPeers.clear()
        runCatching { server?.close() }
        server = null
    }

    companion object {
        val DEFAULT_SERVICE_UUID: UUID =
            UUID.fromString("6f2a4e10-8c31-4c7a-9b2d-574f4c4e4101")
        private const val PROTOCOL_VERSION: Byte = 1
        private const val SOS_IDLE: Byte = 0
        private const val SOS_ACTIVE: Byte = 1
        private const val REQUESTED_MTU = 512
        private const val ATT_WRITE_OVERHEAD = 3
        private const val BLE_FRAME_HEADER_BYTES = 35
        private const val WRITE_TIMEOUT_MS = 5_000L
    }
}
