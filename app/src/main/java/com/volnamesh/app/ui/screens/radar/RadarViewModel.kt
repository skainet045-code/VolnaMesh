package com.volnamesh.app.ui.screens.radar

import android.location.Location
import android.content.Context
import android.hardware.GeomagneticField
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.data.transport.ble.BleDiscoveredPeer
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.data.transport.ble.BleRadioMode
import com.volnamesh.app.data.transport.wifi.WifiDirectTransport
import com.volnamesh.app.data.transport.wifi.WifiDirectPeer
import com.volnamesh.app.domain.transport.TransportStatus
import com.volnamesh.app.data.location.GroupLocationTracker
import com.volnamesh.app.data.settings.AppSettingsStore
import com.volnamesh.app.domain.mesh.GroupLocationPayloadCodec
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.mesh.SosLocationPayload
import com.volnamesh.app.domain.mesh.SosLocationPayloadCodec
import com.volnamesh.app.domain.mesh.SignedSosEnvelope
import com.volnamesh.app.domain.mesh.SignedSosEnvelopeCodec
import com.volnamesh.app.domain.mesh.SosFreshnessPolicy
import com.volnamesh.app.domain.transport.HybridTransportManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import com.volnamesh.app.service.MeshForegroundService
import javax.inject.Inject
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

data class IncomingSos(
    val senderNodeId: String,
    val targetLocation: Location,
    val accuracyMeters: Float,
    val receivedAtEpochMillis: Long,
    val estimatedHops: Int?
)

data class GroupLocationMember(
    val senderNodeId: String,
    val latitude: Double,
    val longitude: Double,
    val speedKmh: Float,
    val batteryPercent: Int,
    val timestampEpochMillis: Long
)

data class RadarUiState(
    val nearbyPeers: List<BleDiscoveredPeer> = emptyList(),
    val incomingSos: IncomingSos? = null,
    val headingDegrees: Float? = null,
    val localLocation: Location? = null,
    val distanceToSosMeters: Float? = null,
    val relativeBearingDegrees: Float? = null,
    val isSendingSos: Boolean = false,
    val ownSosActive: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val groupMembers: List<GroupLocationMember> = emptyList(),
    val sharingLocation: Boolean = false,
    val groupMapMode: Boolean = false,
    val groupChannelId: Int = 1,
    val batteryBeaconEnabled: Boolean = false,
    val wifiPeers: List<WifiDirectPeer> = emptyList(),
    val wifiP2pEnabled: Boolean = false,
    val wifiGroupFormed: Boolean = false,
    val wifiTransportStatus: TransportStatus = TransportStatus.STOPPED,
    val bleTransportStatus: TransportStatus = TransportStatus.STOPPED,
    val bleLongRange: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val wifiActionMessage: String? = null,
    val wifiConnectedCount: Int = 0,
    val mqttTransportStatus: TransportStatus = TransportStatus.STOPPED,
    val mqttDiagnosticMessage: String? = null,
    val bleDiagnosticMessage: String? = null,
    val wifiDiagnosticMessage: String? = null
) {
    val hasSosTarget: Boolean get() = incomingSos != null
}

@HiltViewModel
class RadarViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bleTransport: BleMeshTransport,
    private val wifiDirectTransport: WifiDirectTransport,
    private val transportManager: HybridTransportManager,
    private val compassSensorManager: CompassSensorManager,
    private val channelKeys: ChannelKeyProvider,
    private val packetEncryption: MeshPacketEncryption,
    private val identityStore: NodeIdentityStore,
    private val groupLocationTracker: GroupLocationTracker,
    private val settings: AppSettingsStore
) : ViewModel() {
    private val localNodeId = identityStore.getOrCreateNodeId()
    private val mutableState = MutableStateFlow(RadarUiState())
    val uiState: StateFlow<RadarUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            settings.batteryBeaconEnabled.collect { enabled ->
                mutableState.update { it.copy(batteryBeaconEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            groupLocationTracker.sharing.collect { enabled ->
                mutableState.update { it.copy(sharingLocation = enabled) }
            }
        }
        viewModelScope.launch {
            bleTransport.nearbyPeers.collect { peers -> mutableState.update { it.copy(nearbyPeers = peers) } }
        }
        viewModelScope.launch {
            while (true) { mutableState.update { it.copy(bluetoothEnabled = bleTransport.isBluetoothEnabled, wifiConnectedCount = wifiDirectTransport.connectedPeerCount, bleLongRange = bleTransport.currentRadioMode == BleRadioMode.TURBO && bleTransport.hardwareCapabilities?.codedPhySupported == true) }; delay(2_000L) }
        }
        viewModelScope.launch {
            bleTransport.state.collect { status -> mutableState.update { it.copy(bleTransportStatus = status, bleLongRange = bleTransport.currentRadioMode == BleRadioMode.TURBO && bleTransport.hardwareCapabilities?.codedPhySupported == true) } }
        }
        viewModelScope.launch { wifiDirectTransport.peers.collect { peers -> mutableState.update { it.copy(wifiPeers = peers) } } }
        viewModelScope.launch { wifiDirectTransport.p2pEnabled.collect { enabled -> mutableState.update { it.copy(wifiP2pEnabled = enabled) } } }
        viewModelScope.launch { wifiDirectTransport.groupFormed.collect { formed -> mutableState.update { it.copy(wifiGroupFormed = formed) } } }
        viewModelScope.launch { wifiDirectTransport.state.collect { status -> mutableState.update { it.copy(wifiTransportStatus = status, wifiConnectedCount = wifiDirectTransport.connectedPeerCount) } } }
        viewModelScope.launch { transportManager.bleDiagnostic.collect { message -> mutableState.update { it.copy(bleDiagnosticMessage = message) } } }
        viewModelScope.launch { transportManager.wifiDiagnostic.collect { message -> mutableState.update { it.copy(wifiDiagnosticMessage = message) } } }
        viewModelScope.launch { transportManager.internetBridgeStatus.collect { status -> mutableState.update { it.copy(mqttTransportStatus = status) } } }
        viewModelScope.launch { transportManager.internetBridgeDiagnostic.collect { message -> mutableState.update { it.copy(mqttDiagnosticMessage = message) } } }
        viewModelScope.launch {
            compassSensorManager.headingDegrees.collect { heading ->
                mutableState.update { current ->
                    current.copy(headingDegrees = heading).withNavigation(
                        current.localLocation,
                        heading,
                        current.incomingSos?.targetLocation
                    )
                }
            }
        }
        viewModelScope.launch {
            compassSensorManager.currentLocation.collect { location ->
                mutableState.update { current ->
                    current.copy(localLocation = location).withNavigation(
                        location,
                        current.headingDegrees,
                        current.incomingSos?.targetLocation
                    )
                }
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(15_000L)
                val now = System.currentTimeMillis()
                mutableState.update { current ->
                    current.copy(groupMembers = current.groupMembers.filter {
                        now - it.timestampEpochMillis <= GROUP_LOCATION_MAX_AGE_MILLIS
                    })
                }
            }
        }
        viewModelScope.launch {
            transportManager.incomingPackets.collect { packet ->
                acceptIncomingSos(packet)
                acceptGroupLocation(packet)
            }
        }
    }

    fun discoverWifiPeers() {
        viewModelScope.launch {
            mutableState.update { it.copy(wifiActionMessage = "Запускаем поиск Wi-Fi Direct…", errorMessage = null) }
            try {
                check(transportManager.awaitStarted()) { "Mesh ещё запускается. Повторите поиск через несколько секунд." }
                wifiDirectTransport.discoverPeersNow()
                mutableState.update { it.copy(wifiActionMessage = "Поиск Wi-Fi Direct запущен. Список обновится автоматически.") }
            } catch (exception: Exception) {
                mutableState.update { it.copy(wifiActionMessage = exception.message ?: "Не удалось запустить поиск Wi-Fi Direct.") }
            }
        }
    }

    fun connectWifiPeer(address: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(wifiActionMessage = "Подключаемся к устройству…", errorMessage = null) }
            try {
                check(transportManager.awaitStarted()) { "Mesh ещё не запущен. Откройте эфир и повторите." }
                val accepted = wifiDirectTransport.connectTo(address)
                mutableState.update { it.copy(wifiActionMessage = if (accepted) "Запрос соединения принят Android. Ожидаем создания группы и TCP-соединения." else "Android отклонил запрос соединения. Повторите поиск или попробуйте ещё раз.") }
            } catch (exception: Exception) {
                mutableState.update { it.copy(wifiActionMessage = exception.message ?: "Не удалось подключиться по Wi-Fi Direct.") }
            }
        }
    }

    fun setGroupChannel(channelId: Int) {
        if (channelId !in 1..99) return
        val wasSharing = groupLocationTracker.isActive() || mutableState.value.sharingLocation
        if (channelId == 1) groupLocationTracker.stop()
        mutableState.update {
            it.copy(
                groupChannelId = channelId,
                groupMembers = emptyList(),
                sharingLocation = if (channelId == 1) false else it.sharingLocation
            )
        }
        if (wasSharing && channelId > 1) startGroupSharing(channelId)
    }

    fun startGroupSharing(channelId: Int) {
        try {
            groupLocationTracker.start(channelId)
            mutableState.update { it.copy(sharingLocation = groupLocationTracker.isActive(), errorMessage = null, infoMessage = "Запрашиваем обновления геопозиции…") }
        } catch (exception: Exception) {
            mutableState.update { it.copy(sharingLocation = false, errorMessage = exception.message ?: "Не удалось включить групповой трекинг.") }
        }
    }

    fun stopGroupSharing() {
        groupLocationTracker.stop()
        mutableState.update { it.copy(sharingLocation = false, infoMessage = "Передача геопозиции остановлена.") }
    }

    fun setBatteryBeaconEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.setBatteryBeaconEnabled(enabled)
            if (enabled) {
                context.startService(MeshForegroundService.createCheckBatteryIntent(context))
            }
        }
    }

    fun setGroupMapMode(enabled: Boolean) {
        mutableState.update { it.copy(groupMapMode = enabled) }
    }

    private suspend fun acceptGroupLocation(packet: MeshPacket) {
        if (packet.payloadType != MeshPayloadType.GROUP_LOCATION || packet.senderId == localNodeId ||
            packet.channelId != mutableState.value.groupChannelId
        ) return
        val key = channelKeys.keyFor(packet.channelId) ?: return
        val payload = runCatching {
            GroupLocationPayloadCodec.decode(packetEncryption.open(packet, key))
        }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        if (payload.timestampEpochMillis > now + 30_000L ||
            now - payload.timestampEpochMillis > GROUP_LOCATION_MAX_AGE_MILLIS
        ) return
        mutableState.update { current ->
            val fresh = current.groupMembers.filter {
                now - it.timestampEpochMillis <= GROUP_LOCATION_MAX_AGE_MILLIS &&
                    it.senderNodeId != packet.senderId
            }
            current.copy(
                groupMembers = (fresh + GroupLocationMember(
                    senderNodeId = packet.senderId,
                    latitude = payload.latitude,
                    longitude = payload.longitude,
                    speedKmh = payload.speedKmh,
                    batteryPercent = payload.batteryPercentUnsigned,
                    timestampEpochMillis = payload.timestampEpochMillis
                )).sortedBy { it.senderNodeId }
            )
        }
    }

    fun startSensors() {
        compassSensorManager.start()
    }

    fun stopSensors() {
        compassSensorManager.stop()
    }

    fun refreshLocation() {
        viewModelScope.launch {
            runCatching { compassSensorManager.refreshCurrentLocation() }
                .onSuccess {
                    mutableState.update { it.copy(errorMessage = null, infoMessage = "Координаты устройства обновлены.") }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(errorMessage = error.message ?: "Не удалось получить геопозицию.")
                    }
                }
        }
    }

    fun sendSos(channelId: Int) {
        if (channelId == 1) {
            mutableState.update {
                it.copy(errorMessage = "SOS с координатами доступен только в закрытом канале: ключ открытого канала публичен.")
            }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(isSendingSos = true, errorMessage = null, infoMessage = null) }
            try {
                require(channelId in 2..99) { "Выбери закрытый канал 02–99." }
                val key = requireNotNull(channelKeys.keyFor(channelId)) {
                    "Сначала разблокируй закрытый канал с паролем."
                }
                val location = compassSensorManager.refreshCurrentLocation()
                val locationPayload = SosLocationPayloadCodec.encode(
                    SosLocationPayload(
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracyMeters = location.accuracy.coerceAtLeast(0f),
                        createdAtEpochMillis = System.currentTimeMillis()
                    )
                )
                val packetId = UUID.randomUUID()
                val publicKey = identityStore.getSigningPublicKeyEncoded()
                val signature = identityStore.signWithDeviceKey(
                    SignedSosEnvelopeCodec.signingBytes(
                        senderNodeId = localNodeId,
                        packetId = packetId,
                        channelId = channelId,
                        encodedLocationPayload = locationPayload
                    )
                )
                val signedEnvelope = SignedSosEnvelopeCodec.encode(
                    SignedSosEnvelope(
                        senderNodeId = localNodeId,
                        packetId = packetId,
                        channelId = channelId,
                        encodedPublicKey = publicKey,
                        encodedLocationPayload = locationPayload,
                        signature = signature
                    )
                )
                val packet = packetEncryption.seal(
                    plaintext = signedEnvelope,
                    key = key,
                    senderId = localNodeId,
                    channelId = channelId,
                    payloadType = MeshPayloadType.SOS,
                    packetId = packetId
                )
                check(transportManager.send(packet)) {
                    "SOS не отправлен: нет доступного Mesh-маршрута. Проверь активность эфира и соседние узлы."
                }
                bleTransport.setSosBeacon(active = true)
                mutableState.update {
                    it.copy(
                        ownSosActive = true,
                        infoMessage = "SOS отправлен через Mesh: координаты зашифрованы, подпись устройства добавлена."
                    )
                }
            } catch (exception: Exception) {
                mutableState.update {
                    it.copy(errorMessage = exception.message ?: "Не удалось отправить SOS.")
                }
            } finally {
                mutableState.update { it.copy(isSendingSos = false) }
            }
        }
    }

    fun stopOwnSosBeacon() {
        runCatching { bleTransport.setSosBeacon(active = false) }
            .onSuccess {
                mutableState.update {
                    it.copy(
                        ownSosActive = false,
                        infoMessage = "SOS-маяк выключен. Уже отправленные пакеты остаются в Mesh-сети."
                    )
                }
            }
            .onFailure { error ->
                mutableState.update { it.copy(errorMessage = error.message ?: "Не удалось выключить SOS-маяк.") }
            }
    }

    fun dismissIncomingSos() {
        mutableState.update { current ->
            current.copy(
                incomingSos = null,
                distanceToSosMeters = null,
                relativeBearingDegrees = null,
                infoMessage = "Карточка SOS скрыта."
            )
        }
    }

    fun clearMessages() {
        mutableState.update { it.copy(errorMessage = null, infoMessage = null) }
    }

    fun clearWifiActionMessage() {
        mutableState.update { it.copy(wifiActionMessage = null) }
    }

    private suspend fun acceptIncomingSos(packet: MeshPacket) {
        if (packet.senderId == localNodeId ||
            packet.payloadType !in setOf(MeshPayloadType.SOS, MeshPayloadType.SOS_BEACON) ||
            packet.channelId == 1
        ) return
        val key = channelKeys.keyFor(packet.channelId) ?: return
        val payload = runCatching {
            SignedSosEnvelopeCodec.verifyAndDecode(
                encoded = packetEncryption.open(packet, key),
                expectedSenderNodeId = packet.senderId,
                expectedPacketId = packet.packetId,
                expectedChannelId = packet.channelId
            )
        }.getOrNull() ?: return

        val now = System.currentTimeMillis()
        if (!SosFreshnessPolicy.isFresh(
                createdAtEpochMillis = payload.createdAtEpochMillis,
                nowEpochMillis = now,
                maxAgeMillis = SOS_MAX_AGE_MS,
                futureToleranceMillis = FUTURE_TIMESTAMP_TOLERANCE_MS
            )
        ) return

        val target = Location("volnamesh-sos").apply {
            latitude = payload.latitude
            longitude = payload.longitude
            accuracy = payload.accuracyMeters
            time = payload.createdAtEpochMillis
        }
        val hops = (MeshPacket.DEFAULT_TTL - packet.ttl).coerceIn(0, MeshPacket.DEFAULT_TTL)
        mutableState.update { current ->
            current.copy(
                incomingSos = IncomingSos(
                    senderNodeId = packet.senderId,
                    targetLocation = target,
                    accuracyMeters = payload.accuracyMeters,
                    receivedAtEpochMillis = now,
                    estimatedHops = hops.takeIf { it > 0 }
                ),
                errorMessage = null,
                infoMessage = "Получен SOS с действительной подписью ключа устройства. Для расчёта направления обновляем координаты."
            ).withNavigation(
                current.localLocation,
                current.headingDegrees,
                target
            )
        }

    }

    private fun RadarUiState.withNavigation(
        ownLocation: Location?,
        heading: Float?,
        target: Location?
    ): RadarUiState {
        if (ownLocation == null || target == null || heading == null) {
            return copy(distanceToSosMeters = null, relativeBearingDegrees = null)
        }
        val distance = ownLocation.distanceTo(target)
        val absoluteBearing = ownLocation.bearingTo(target)

        // SensorManager reports magnetic azimuth; Location.bearingTo uses true north.
        // Apply the local geomagnetic declination before calculating the relative arrow.
        val declination = GeomagneticField(
            ownLocation.latitude.toFloat(),
            ownLocation.longitude.toFloat(),
            ownLocation.altitude.toFloat(),
            System.currentTimeMillis()
        ).declination
        val trueHeading = (heading + declination + 360f) % 360f
        val relative = ((absoluteBearing - trueHeading) % 360f + 360f) % 360f

        return copy(
            distanceToSosMeters = distance.takeIf { it.isFinite() },
            relativeBearingDegrees = relative.takeIf { distance > 1f && it.isFinite() }
        )
    }

    companion object {
        private const val GROUP_LOCATION_MAX_AGE_MILLIS = 2 * 60 * 1000L
        private const val SOS_MAX_AGE_MS = 5 * 60 * 1000L
        private const val FUTURE_TIMESTAMP_TOLERANCE_MS = 30_000L
    }
}
