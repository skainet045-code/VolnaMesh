package com.volnamesh.app.data.transport.classic

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.volnamesh.app.data.transport.wifidirect.SocketPacketConnection
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.transport.MeshTransport
import com.volnamesh.app.domain.mesh.transport.TransportConnectionState
import com.volnamesh.app.domain.mesh.transport.TransportId
import com.volnamesh.app.domain.mesh.transport.TransportStatus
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

/**
 * Bluetooth Classic RFCOMM fallback for higher-rate streams when Wi-Fi Direct is unavailable.
 * It shares the same bounded socket frame protocol and never replaces BLE discovery.
 */
@SuppressLint("MissingPermission")
class BluetoothClassicTransport(context: Context) : MeshTransport {
    override val id = TransportId.BLUETOOTH_CLASSIC
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = manager?.adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val _status = MutableStateFlow(TransportStatus())
    override val status = _status.asStateFlow()
    private val _incoming = MutableSharedFlow<MeshPacket>(extraBufferCapacity = 128)
    override val incoming: Flow<MeshPacket> = _incoming.asSharedFlow()
    private val peers = ConcurrentHashMap<String, SocketPacketConnection>()
    private val connecting = ConcurrentHashMap.newKeySet<String>()
    private var serverSocket: BluetoothServerSocket? = null
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (device != null) connect(device)
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    if (running.get()) scope.launch {
                        delay(DISCOVERY_RESTART_DELAY_MS)
                        startDiscovery()
                    }
                }
            }
        }
    }

    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            check(adapter != null && adapter.isEnabled) { "Bluetooth Classic is unavailable or disabled" }
            check(hasPermissions()) { "Bluetooth permissions have not been granted" }
            serverSocket = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
            _status.value = TransportStatus(TransportConnectionState.DISCOVERING)
            scope.launch { acceptLoop() }
            startDiscovery()
        } catch (error: Throwable) {
            running.set(false)
            cleanup()
            _status.value = TransportStatus(
                TransportConnectionState.FAILED,
                lastError = error.message ?: "RFCOMM start failed"
            )
            throw error
        }
    }

    override suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { adapter?.cancelDiscovery() }
        cleanup()
        _status.value = TransportStatus(TransportConnectionState.STOPPED)
    }

    override suspend fun send(packet: MeshPacket): Result<Unit> = runCatching {
        check(running.get()) { "Bluetooth Classic transport is stopped" }
        val payload = MeshPacketCodec.encode(packet)
        val active = peers.values.toList()
        check(active.isNotEmpty()) { "No RFCOMM peers connected" }
        var sent = 0
        val errors = mutableListOf<Throwable>()
        active.forEach { connection ->
            try {
                connection.send(payload)
                sent++
            } catch (error: Throwable) {
                errors += error
            }
        }
        check(sent > 0) { errors.firstOrNull()?.message ?: "RFCOMM send failed" }
    }

    private suspend fun acceptLoop() {
        while (running.get()) {
            try {
                val socket = serverSocket?.accept() ?: break
                attach(socket)
            } catch (error: Throwable) {
                if (running.get()) {
                    _status.value = _status.value.copy(
                        state = TransportConnectionState.DEGRADED,
                        lastError = error.message
                    )
                    delay(500)
                }
            }
        }
    }

    private fun connect(device: BluetoothDevice) {
        if (!running.get() || !hasPermissions() ||
            peers.containsKey(device.address) || !connecting.add(device.address)
        ) return
        scope.launch {
            val socket = runCatching {
                adapter?.cancelDiscovery()
                device.createRfcommSocketToServiceRecord(SERVICE_UUID).also { it.connect() }
            }.getOrElse { error ->
                connecting.remove(device.address)
                _status.value = _status.value.copy(
                    state = TransportConnectionState.DEGRADED,
                    lastError = error.message
                )
                return@launch
            }
            connecting.remove(device.address)
            attach(socket)
        }
    }

    private fun attach(socket: BluetoothSocket) {
        val key = socket.remoteDevice.address
        if (peers.containsKey(key)) {
            runCatching { socket.close() }
            return
        }
        val connection = SocketPacketConnection(
            input = socket.inputStream,
            output = socket.outputStream,
            closeAction = { socket.close() },
            scope = scope,
            onFrame = { frame -> _incoming.emit(MeshPacketCodec.decode(frame)) },
            onClosed = {
                peers.remove(key)
                updateStatus()
            }
        )
        peers[key] = connection
        connection.start()
        updateStatus()
    }

    private fun startDiscovery() {
        if (!running.get() || !hasPermissions()) return
        if (adapter?.isDiscovering == true) return
        val started = adapter?.startDiscovery() == true
        if (!started) {
            _status.value = _status.value.copy(
                state = TransportConnectionState.DEGRADED,
                lastError = "Bluetooth Classic discovery could not start"
            )
        }
    }

    private fun updateStatus() {
        _status.value = _status.value.copy(
            state = if (peers.isNotEmpty()) TransportConnectionState.CONNECTED
                else TransportConnectionState.DISCOVERING,
            connectedPeers = peers.size
        )
    }

    private fun hasPermissions(): Boolean {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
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
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(receiver) }
            receiverRegistered = false
        }
        runCatching { adapter?.cancelDiscovery() }
        runCatching { serverSocket?.close() }
        serverSocket = null
        peers.values.forEach(SocketPacketConnection::close)
        peers.clear()
        connecting.clear()
    }

    companion object {
        const val SERVICE_UUID_STRING = "6f2a4e10-8c31-4c7a-9b2d-574f4c4e4102"
        private val SERVICE_UUID = UUID.fromString(SERVICE_UUID_STRING)
        private const val SERVICE_NAME = "VolnaMesh RFCOMM"
        private const val DISCOVERY_RESTART_DELAY_MS = 15_000L
    }
}
