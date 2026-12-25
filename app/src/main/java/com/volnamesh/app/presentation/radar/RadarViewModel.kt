package com.volnamesh.app.presentation.radar

import android.location.Location
import android.hardware.GeomagneticField
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.core.identity.LocalProfileStore
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.data.transport.ble.BleDiscoveredPeer
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.sos.CompassMath
import com.volnamesh.app.domain.sos.SosPayload
import com.volnamesh.app.domain.sos.SosPayloadCodec
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.util.CompassSensorManager
import com.volnamesh.app.util.DeviceLocationSource
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReceivedSos(
    val packetId: UUID,
    val senderId: String,
    val channelId: Int,
    val payload: SosPayload
)

data class RadarUiState(
    val discoveredPeers: List<BleDiscoveredPeer> = emptyList(),
    val localLocation: Location? = null,
    val deviceAzimuthDegrees: Float? = null,
    val latestSos: ReceivedSos? = null,
    val targetDistanceMeters: Float? = null,
    val targetRelativeBearingDegrees: Float? = null,
    val compassAvailable: Boolean = false,
    val locationAvailable: Boolean = false,
    val isSendingSos: Boolean = false,
    val sosBeaconActive: Boolean = false,
    val errorMessage: String? = null
)

/** Real BLE radar, GPS, sensors, encrypted SOS transmit and receive state. */
@HiltViewModel
class RadarViewModel @Inject constructor(
    private val bleTransport: BleMeshTransport,
    private val transportManager: HybridTransportManager,
    private val channelKeys: ChannelKeyProvider,
    private val packetEncryption: MeshPacketEncryption,
    private val profileStore: LocalProfileStore,
    private val identityStore: NodeIdentityStore,
    private val compassSensorManager: CompassSensorManager,
    private val locationSource: DeviceLocationSource
) : ViewModel() {
    private val nodeId = identityStore.getOrCreateNodeId()
    private val mutableUiState = MutableStateFlow(
        RadarUiState(
            discoveredPeers = bleTransport.discoveredPeers.value,
            compassAvailable = compassSensorManager.isAvailable
        )
    )
    val uiState: StateFlow<RadarUiState> = mutableUiState.asStateFlow()

    private var beaconJob: Job? = null

    init {
        viewModelScope.launch {
            bleTransport.discoveredPeers.collect { peers ->
                mutableUiState.update { it.copy(discoveredPeers = peers) }
            }
        }
        viewModelScope.launch {
            locationSource.location.collect { location ->
                mutableUiState.update { it.copy(localLocation = location, locationAvailable = location != null) }
                refreshCompassGeometry()
            }
        }
        viewModelScope.launch {
            compassSensorManager.azimuthDegrees.collect { azimuth ->
                mutableUiState.update { it.copy(deviceAzimuthDegrees = azimuth) }
                refreshCompassGeometry()
            }
        }
        viewModelScope.launch {
            transportManager.incomingPackets.collect { packet ->
                receiveSosPacket(packet)
            }
        }
    }

    fun startSensors(locationPermissionGranted: Boolean) {
        val compassStarted = compassSensorManager.start()
        val locationStarted = if (locationPermissionGranted) locationSource.start() else false
        mutableUiState.update {
            it.copy(
                compassAvailable = compassStarted,
                locationAvailable = locationStarted && locationSource.location.value != null,
                errorMessage = when {
                    !compassStarted -> "На устройстве нет доступных датчиков компаса."
                    !locationPermissionGranted -> "Разреши геолокацию, чтобы отправлять SOS и видеть направление."
                    !locationStarted -> "GPS недоступен. Проверь разрешение и включи геолокацию."
                    else -> null
                }
            )
        }
    }

    fun stopSensors() {
        locationSource.stop()
        compassSensorManager.stop()
    }

    fun sendSos(channelId: Int) {
        viewModelScope.launch {
            val location = locationSource.location.value
            if (location == null) {
                mutableUiState.update {
                    it.copy(errorMessage = "Нет актуальной GPS-координаты. SOS не отправлен.")
                }
                return@launch
            }
            val key = channelKeys.keyFor(channelId)
            if (key == null) {
                mutableUiState.update {
                    it.copy(errorMessage = "Сначала открой выбранный канал по паролю.")
                }
                return@launch
            }

            mutableUiState.update { it.copy(isSendingSos = true, errorMessage = null) }
            val payload = SosPayload(
                timestampEpochMillis = System.currentTimeMillis(),
                latitude = location.latitude,
                longitude = location.longitude,
                callSign = profileStore.callSign() ?: "NODE-" + nodeId.takeLast(4).uppercase()
            )

            val encryptedPacket = runCatching {
                packetEncryption.seal(
                    plaintext = SosPayloadCodec.encode(payload),
                    key = key,
                    senderId = nodeId,
                    recipientId = MeshPacket.BROADCAST_RECIPIENT,
                    channelId = channelId,
                    payloadType = MeshPayloadType.SOS
                )
            }.getOrElse { error ->
                mutableUiState.update {
                    it.copy(
                        isSendingSos = false,
                        errorMessage = error.message ?: "Не удалось сформировать SOS-пакет."
                    )
                }
                return@launch
            }

            // The BLE advertisement is only a short SOS marker; never put GPS in cleartext.
            val beaconActivated = runCatching {
                bleTransport.setSosBeacon(active = true)
            }.isSuccess
            // A bridge/router exception must not prevent the BLE beacon's expiry timer.
            val deliveredToMesh = runCatching {
                transportManager.send(encryptedPacket)
            }.getOrDefault(false)
            mutableUiState.update {
                it.copy(
                    isSendingSos = false,
                    sosBeaconActive = beaconActivated,
                    errorMessage = when {
                        deliveredToMesh -> "SOS отправлен в Mesh-сеть."
                        beaconActivated -> "BLE SOS-маяк включён. Mesh-пакет пока не доставлен соседнему узлу."
                        else -> "SOS-пакет не доставлен: рядом пока нет доступного Mesh-транспорта."
                    }
                )
            }
            if (beaconActivated) {
                beaconJob?.cancel()
                beaconJob = viewModelScope.launch {
                    delay(SOS_BEACON_DURATION_MS)
                    runCatching { bleTransport.setSosBeacon(active = false) }
                    mutableUiState.update { it.copy(sosBeaconActive = false) }
                }
            }
        }
    }

    fun clearLatestSos() {
        mutableUiState.update {
            it.copy(
                latestSos = null,
                targetDistanceMeters = null,
                targetRelativeBearingDegrees = null
            )
        }
    }

    fun clearError() {
        mutableUiState.update { it.copy(errorMessage = null) }
    }

    private fun receiveSosPacket(packet: MeshPacket) {
        if (packet.senderId == nodeId || packet.payloadType != MeshPayloadType.SOS) return
        val key = channelKeys.keyFor(packet.channelId) ?: return
        val payload = runCatching {
            SosPayloadCodec.decode(packetEncryption.open(packet, key))
        }.getOrNull() ?: return

        mutableUiState.update {
            it.copy(
                latestSos = ReceivedSos(
                    packetId = packet.packetId,
                    senderId = packet.senderId,
                    channelId = packet.channelId,
                    payload = payload
                ),
                errorMessage = if (packet.channelId == 1) {
                    "SOS получен в открытом канале 01. Его участники могут прочитать координаты."
                } else {
                    "Получен зашифрованный SOS-сигнал."
                }
            )
        }
        refreshCompassGeometry()
    }

    private fun refreshCompassGeometry() {
        val current = mutableUiState.value
        val origin = current.localLocation
        val target = current.latestSos?.payload ?: run {
            mutableUiState.update {
                it.copy(targetDistanceMeters = null, targetRelativeBearingDegrees = null)
            }
            return
        }
        val azimuth = current.deviceAzimuthDegrees
        if (origin == null || azimuth == null) {
            mutableUiState.update {
                it.copy(targetDistanceMeters = null, targetRelativeBearingDegrees = null)
            }
            return
        }

        val result = FloatArray(2)
        Location.distanceBetween(
            origin.latitude,
            origin.longitude,
            target.latitude,
            target.longitude,
            result
        )
        val declination = GeomagneticField(
            origin.latitude.toFloat(),
            origin.longitude.toFloat(),
            origin.altitude.toFloat(),
            System.currentTimeMillis()
        ).declination
        val trueHeading = CompassMath.normalize(azimuth + declination)
        mutableUiState.update {
            it.copy(
                targetDistanceMeters = result[0],
                targetRelativeBearingDegrees = CompassMath.relativeHeading(trueHeading, result[1])
            )
        }
    }

    override fun onCleared() {
        beaconJob?.cancel()
        if (mutableUiState.value.sosBeaconActive) {
            runCatching { bleTransport.setSosBeacon(active = false) }
        }
        stopSensors()
        super.onCleared()
    }

    companion object {
        private const val SOS_BEACON_DURATION_MS = 30_000L
    }
}
