package com.volnamesh.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationManager
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.volnamesh.app.MainActivity
import com.volnamesh.app.R
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.core.identity.LocalProfileStore
import com.volnamesh.app.data.power.DeadManBatteryMonitor
import com.volnamesh.app.core.audio.AudioRouteManager
import com.volnamesh.app.core.audio.PttChannelStore
import com.volnamesh.app.core.power.MeshSystemMonitor
import com.volnamesh.app.core.power.PowerProfile
import com.volnamesh.app.data.audio.HardwarePttController
import com.volnamesh.app.data.audio.PttAudioPlayer
import com.volnamesh.app.data.audio.PttAudioRecorder
import com.volnamesh.app.data.location.GroupLocationTracker
import com.volnamesh.app.data.chat.VoiceNotePacketStore
import com.volnamesh.app.data.chat.ChatMessageDao
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPayloadType
import com.volnamesh.app.domain.mesh.SosLocationPayload
import com.volnamesh.app.domain.mesh.SosLocationPayloadCodec
import com.volnamesh.app.domain.mesh.SignedSosEnvelope
import com.volnamesh.app.domain.mesh.SignedSosEnvelopeCodec
import com.volnamesh.app.domain.mesh.SosFreshnessPolicy
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.domain.audio.PttKeyAction
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.domain.transport.NetworkMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.inject.Inject

/**
 * Owns the visible Mesh lifetime, headset media session and audio CPU wake lock.
 * Microphone FGS type is requested from a visible Activity after RECORD_AUDIO
 * permission is granted; the service never attempts to bypass background-start rules.
 */
@AndroidEntryPoint
class MeshForegroundService : Service() {
    @Inject lateinit var transportManager: HybridTransportManager
    @Inject lateinit var systemMonitor: MeshSystemMonitor
    @Inject lateinit var bleTransport: BleMeshTransport
    @Inject lateinit var pttAudioPlayer: PttAudioPlayer
    @Inject lateinit var pttAudioRecorder: PttAudioRecorder
    @Inject lateinit var voiceNotePacketStore: VoiceNotePacketStore
    @Inject lateinit var chatMessageDao: ChatMessageDao
    @Inject lateinit var groupLocationTracker: GroupLocationTracker
    @Inject lateinit var deadManBatteryMonitor: DeadManBatteryMonitor
    @Inject lateinit var channelKeys: ChannelKeyProvider
    @Inject lateinit var packetEncryption: MeshPacketEncryption
    @Inject lateinit var identityStore: NodeIdentityStore
    @Inject lateinit var localProfileStore: LocalProfileStore
    @Inject lateinit var hardwarePttController: HardwarePttController
    @Inject lateinit var pttChannelStore: PttChannelStore
    @Inject lateinit var audioRouteManager: AudioRouteManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var managerStartJob: Job? = null
    private var voiceNoteOutboxRetryJob: Job? = null
    private var outgoingOutboxRetryJob: Job? = null
    private var incomingSosAlertJob: Job? = null
    private var notificationJob: Job? = null
    private var hardwarePttJob: Job? = null
    private var wakeLockObserverJob: Job? = null
    private var wakeLockRenewalJob: Job? = null
    private var hardwarePttTimeoutJob: Job? = null
    private var batteryGuardReceiver: BatteryGuardReceiver? = null
    @Volatile private var batteryBeaconRetryJob: Job? = null
    private val recentSosAlertAt = mutableMapOf<String, Long>()
    private var mediaSession: MediaSession? = null
    private var audioWakeLock: PowerManager.WakeLock? = null
    @Volatile private var microphoneForegroundEnabled = false
    @Volatile private var locationForegroundEnabled = false
    @Volatile private var batteryLocationEnabled = false
    @Volatile private var hardwarePttActive = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        createMediaSession()
        observeHardwarePttEvents()
        observeAudioWakeLock()
        registerBatteryGuardReceiver()
        scheduleBatteryBeaconRetry()
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CHECK_BATTERY) {
            val stickyBatteryState = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            batteryGuardReceiver?.onReceive(this, stickyBatteryState)
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP_BATTERY_LOCATION) {
            batteryLocationEnabled = false
            locationForegroundEnabled = groupLocationTracker.isActive()
            updateLocationForegroundType()
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP_LOCATION) {
            groupLocationTracker.stop()
            locationForegroundEnabled = batteryLocationEnabled
            updateLocationForegroundType()
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            serviceScope.launch {
                hardwarePttTimeoutJob?.cancel()
                hardwarePttTimeoutJob = null
                hardwarePttActive = false
                hardwarePttController.releaseActivePress()
                groupLocationTracker.stop()
                locationForegroundEnabled = false
                batteryLocationEnabled = false
                notificationJob?.cancel()
                voiceNoteOutboxRetryJob?.cancel()
                voiceNoteOutboxRetryJob = null
                outgoingOutboxRetryJob?.cancel()
                outgoingOutboxRetryJob = null
                incomingSosAlertJob?.cancel()
                incomingSosAlertJob = null
                batteryBeaconRetryJob?.cancel()
                batteryBeaconRetryJob = null
                runCatching { pttAudioRecorder.stop(downgradeForegroundService = false) }
                runCatching { pttAudioPlayer.stop() }
                runCatching { transportManager.stop() }
                runCatching { audioRouteManager.stop() }
                systemMonitor.stop()
                microphoneForegroundEnabled = false
                microphoneForegroundActive = false
                releaseAudioWakeLock()
                ServiceCompat.stopForeground(this@MeshForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                serviceRunning = false
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }

        val requestedMicrophone = intent?.getBooleanExtra(EXTRA_MICROPHONE, false) == true
        val requestedLocation = intent?.getBooleanExtra(EXTRA_LOCATION, false) == true
        val requestedBatteryLocation = intent?.getBooleanExtra(EXTRA_BATTERY_LOCATION, false) == true
        if (requestedMicrophone && !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if ((requestedLocation || requestedBatteryLocation) &&
            !hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Once the user starts a microphone-eligible foreground session, keep the declared
        // microphone type until the service is explicitly stopped. AudioRecord is still opened
        // only for a PTT press and is closed on release.
        microphoneForegroundEnabled = microphoneForegroundEnabled || requestedMicrophone
        batteryLocationEnabled = batteryLocationEnabled || requestedBatteryLocation
        locationForegroundEnabled = locationForegroundEnabled || requestedLocation || requestedBatteryLocation
        microphoneForegroundActive = microphoneForegroundEnabled

        val foregroundTypes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && microphoneForegroundEnabled) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
                (if (locationForegroundEnabled) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        } else {
            0
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(bleTransport.peerCount.value, transportManager.networkMode.value),
            foregroundTypes
        )
        serviceRunning = true

        systemMonitor.start()
        audioRouteManager.start()
        if (managerStartJob?.isActive != true) {
            managerStartJob = serviceScope.launch {
                try {
                    transportManager.start()
                    startIncomingSosAlerts()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    showPttMessage(
                        exception.message?.let { "Не удалось запустить Mesh: $it" }
                            ?: "Не удалось запустить Mesh. Проверьте разрешения и повторите запуск."
                    )
                    return@launch
                }

                startVoiceNoteOutboxRetry()
                startOutgoingOutboxRetry()
                try {
                    pttAudioPlayer.start()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    showPttMessage(
                        exception.message?.let { "Mesh работает, но аудиоприём недоступен: $it" }
                            ?: "Mesh работает, но аудиоприём недоступен."
                    )
                }
                observeNotificationState()
            }
        }
        return START_STICKY
    }

    private fun updateLocationForegroundType() {
        if (!serviceRunning) return
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && microphoneForegroundEnabled) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
                (if (locationForegroundEnabled) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        } else 0
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(bleTransport.peerCount.value, transportManager.networkMode.value),
            types
        )
    }

    private fun registerBatteryGuardReceiver() {
        if (batteryGuardReceiver != null) return
        val receiver = BatteryGuardReceiver { percent, charging ->
            serviceScope.launch(Dispatchers.IO) {
                val claimed = runCatching {
                    deadManBatteryMonitor.onBatteryChanged(percent, charging)
                }.getOrDefault(false)
                if (claimed) {
                    var accepted = false
                    try {
                        accepted = sendAutomaticBatteryBeacon(percent)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        accepted = false
                    }
                    val finalized = if (accepted) {
                        runCatching { deadManBatteryMonitor.markBeaconAccepted() }.isSuccess
                    } else false
                    if (!accepted || !finalized) scheduleBatteryBeaconRetry()
                }
            }
        }
        batteryGuardReceiver = receiver
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
    }

    private fun scheduleBatteryBeaconRetry() {
        if (batteryBeaconRetryJob?.isActive == true) return
        batteryBeaconRetryJob = serviceScope.launch(Dispatchers.IO) {
            delay(BATTERY_BEACON_RETRY_INTERVAL_MILLIS)
            batteryBeaconRetryJob = null
            val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            batteryGuardReceiver?.onReceive(this@MeshForegroundService, sticky)
        }
    }

    private suspend fun sendAutomaticBatteryBeacon(percent: Int): Boolean {
        if (!transportManager.awaitStarted(10_000L)) {
            showPttMessage("АВТО-МАЯК 5%: Mesh-транспорт не запущен, повторим при следующем событии батареи.")
            return false
        }
        val location = lastRecentLocation()
        val callSign = localProfileStore.callSign()?.takeIf { it.isNotBlank() } ?: identityStore.getOrCreateNodeId()
        val coordinateText = location?.let {
            val lat = String.format(java.util.Locale.US, "%.6f", it.latitude)
            val lon = String.format(java.util.Locale.US, "%.6f", it.longitude)
            "$lat, $lon • https://maps.google.com/?q=$lat,$lon"
        } ?: "координаты недоступны (нет свежего GPS-fix)"
        val activeChannels = (listOf(1) + (2..99)).filter { channelKeys.keyFor(it) != null }
        val emergencyPackets = mutableListOf<MeshPacket>()
        for (channelId in activeChannels) {
            val key = channelKeys.keyFor(channelId) ?: continue
            val alertText = if (channelId == 1) {
                "⚠️ АВТО-МАЯК РАЗРЯДА: У $callSign осталось $percent% батареи! Координаты не публикуются в открытом эфире; откройте закрытый канал."
            } else {
                "⚠️ АВТО-МАЯК РАЗРЯДА: У $callSign осталось $percent% батареи! Последние координаты: $coordinateText"
            }
            if (channelId > 1 && location != null) {
                val payload = SosLocationPayloadCodec.encode(
                    SosLocationPayload(
                        latitude = location.latitude,
                        longitude = location.longitude,
                        accuracyMeters = location.accuracy.takeIf { it.isFinite() }?.coerceIn(0f, 50_000f) ?: 0f,
                        createdAtEpochMillis = location.time.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                )
                val packetId = UUID.randomUUID()
                val senderId = identityStore.getOrCreateNodeId()
                val signature = identityStore.signWithDeviceKey(
                    SignedSosEnvelopeCodec.signingBytes(senderId, packetId, channelId, payload)
                )
                val envelope = SignedSosEnvelopeCodec.encode(
                    SignedSosEnvelope(
                        senderNodeId = senderId,
                        packetId = packetId,
                        channelId = channelId,
                        encodedPublicKey = identityStore.getSigningPublicKeyEncoded(),
                        encodedLocationPayload = payload,
                        signature = signature
                    )
                )
                val sosPacket = packetEncryption.seal(
                    plaintext = envelope,
                    key = key,
                    senderId = senderId,
                    channelId = channelId,
                    payloadType = MeshPayloadType.SOS_BEACON,
                    packetId = packetId
                )
                emergencyPackets += sosPacket
            }
            val textPacket = packetEncryption.seal(
                plaintext = alertText.toByteArray(StandardCharsets.UTF_8),
                key = key,
                senderId = identityStore.getOrCreateNodeId(),
                channelId = channelId,
                payloadType = MeshPayloadType.SOS_BEACON_TEXT
            )
            emergencyPackets += textPacket
        }
        var acceptedCount = 0
        emergencyPackets.forEach { packet ->
            var accepted = false
            for (attempt in 0..2) {
                accepted = try {
                    transportManager.send(packet, retryPreviouslyAcceptedPacket = attempt > 0)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (accepted) break
                if (attempt < 2) delay(5_000L * (attempt + 1))
            }
            if (accepted) acceptedCount++
        }
        showPttMessage(
            when {
                emergencyPackets.isNotEmpty() && acceptedCount == emergencyPackets.size ->
                    "АВТО-МАЯК 5% принят транспортом • $callSign"
                acceptedCount > 0 ->
                    "АВТО-МАЯК 5% частично принят транспортом ($acceptedCount из ${emergencyPackets.size}); повтор не создаётся."
                else -> "АВТО-МАЯК 5% не принят транспортом. Попытка будет повторена."
            }
        )
        return acceptedCount > 0
    }

    @SuppressLint("MissingPermission")
    private fun lastRecentLocation(): Location? {
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) return null
        val manager = getSystemService(LocationManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        return manager.getProviders(true).asSequence()
            .mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
            .filter { it.latitude.isFinite() && it.longitude.isFinite() }
            .filter { it.time > 0L && now - it.time in 0L..MAX_BATTERY_BEACON_LOCATION_AGE_MILLIS }
            .maxByOrNull { it.time }
    }

    private fun startIncomingSosAlerts() {
        if (incomingSosAlertJob?.isActive == true) return
        incomingSosAlertJob = serviceScope.launch(Dispatchers.IO) {
            while (true) {
                val pending = try {
                    chatMessageDao.getPendingIncomingSosPackets(INCOMING_SOS_BATCH_SIZE)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    kotlinx.coroutines.delay(INCOMING_SOS_RETRY_INTERVAL_MILLIS)
                    continue
                }

                for (row in pending) {
                    val packet = try {
                        MeshPacketCodec.decode(row.encodedPacket)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        try {
                            chatMessageDao.markIncomingPacketProcessed(row.packetId)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Leave it queued if Room cannot record the terminal decision.
                        }
                        continue
                    }
                    if (packet.payloadType !in setOf(
                            MeshPayloadType.SOS_BEACON_TEXT,
                            MeshPayloadType.SOS,
                            MeshPayloadType.SOS_BEACON
                        )
                    ) continue

                    val localNodeId = identityStore.getOrCreateNodeId()
                    if (packet.senderId == localNodeId ||
                        packet.recipientId !in listOf(MeshPacket.BROADCAST_RECIPIENT, localNodeId)
                    ) {
                        try {
                            chatMessageDao.markIncomingPacketProcessed(row.packetId)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Retry the terminal decision on the next pass.
                        }
                        continue
                    }

                    if (packet.payloadType in setOf(MeshPayloadType.SOS, MeshPayloadType.SOS_BEACON) &&
                        packet.channelId == 1
                    ) {
                        try {
                            chatMessageDao.markIncomingPacketProcessed(row.packetId)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Retry the terminal decision on the next pass.
                        }
                        continue
                    }

                    val key = channelKeys.keyFor(packet.channelId) ?: continue
                    when (packet.payloadType) {
                        MeshPayloadType.SOS_BEACON_TEXT -> {
                            val text = try {
                                com.volnamesh.app.ui.screens.chat.ChatTextCodec.decode(
                                    packetEncryption.open(packet, key)
                                )
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            if (text == null) {
                                try {
                                    chatMessageDao.markIncomingPacketProcessed(row.packetId)
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    // Keep the row for a later terminal-state write.
                                }
                                continue
                            }

                            val ingress = runCatching {
                                com.volnamesh.app.domain.transport.MeshTransportId.valueOf(row.ingress)
                            }.getOrNull()
                            val routeLabel = when (ingress) {
                                com.volnamesh.app.domain.transport.MeshTransportId.BLE -> "Получено через BLE"
                                com.volnamesh.app.domain.transport.MeshTransportId.WIFI_DIRECT -> "Получено через Wi-Fi Direct"
                                com.volnamesh.app.domain.transport.MeshTransportId.INTERNET_MQTT -> "Получено через Интернет-мост"
                                null -> "Получено через Mesh"
                            }
                            val conversation = if (packet.recipientId == MeshPacket.BROADCAST_RECIPIENT) {
                                ""
                            } else listOf(packet.senderId, packet.recipientId).sorted().joinToString(":")
                            try {
                                chatMessageDao.insert(
                                    com.volnamesh.app.data.chat.ChatMessageEntity(
                                        packetId = packet.packetId.toString(),
                                        channelId = packet.channelId,
                                        senderId = packet.senderId,
                                        recipientId = packet.recipientId,
                                        conversationId = conversation,
                                        payloadType = packet.payloadType.wireValue,
                                        timestampEpochMillis = packet.timestampEpochMillis,
                                        encodedPacket = MeshPacketCodec.encode(packet),
                                        routeLabel = routeLabel
                                    )
                                )
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                continue
                            }

                            if (text.startsWith(AUTO_BATTERY_BEACON_PREFIX) &&
                                shouldPlaySosAlert(packet.senderId)
                            ) {
                                playIncomingSosAlert(packet.senderId)
                            }
                        }
                        MeshPayloadType.SOS, MeshPayloadType.SOS_BEACON -> {
                            val payload = try {
                                SignedSosEnvelopeCodec.verifyAndDecode(
                                    encoded = packetEncryption.open(packet, key),
                                    expectedSenderNodeId = packet.senderId,
                                    expectedPacketId = packet.packetId,
                                    expectedChannelId = packet.channelId
                                )
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            if (payload == null) {
                                try {
                                    chatMessageDao.markIncomingPacketProcessed(row.packetId)
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    // Keep the row for a later terminal-state write.
                                }
                                continue
                            }
                            val now = System.currentTimeMillis()
                            if (SosFreshnessPolicy.isFresh(
                                    createdAtEpochMillis = payload.createdAtEpochMillis,
                                    nowEpochMillis = now,
                                    maxAgeMillis = SOS_ALERT_MAX_AGE_MILLIS,
                                    futureToleranceMillis = SOS_ALERT_FUTURE_TOLERANCE_MILLIS
                                ) && shouldPlaySosAlert(packet.senderId)
                            ) {
                                playIncomingSosAlert(packet.senderId)
                            }
                        }
                        else -> Unit
                    }

                    try {
                        chatMessageDao.markIncomingPacketProcessed(row.packetId)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The effect may be repeated after a DB failure; the sender/time
                        // deduplicator suppresses repeated audible alerts in this process.
                    }
                }
                kotlinx.coroutines.delay(INCOMING_SOS_RETRY_INTERVAL_MILLIS)
            }
        }
    }

    private fun shouldPlaySosAlert(senderId: String): Boolean {
        val now = System.currentTimeMillis()
        val previous = recentSosAlertAt[senderId]
        if (previous != null && now - previous < SOS_ALERT_DEDUPLICATION_MILLIS) return false
        recentSosAlertAt[senderId] = now
        recentSosAlertAt.entries.removeAll { now - it.value > SOS_ALERT_DEDUPLICATION_MILLIS * 4 }
        return true
    }

    private fun playIncomingSosAlert(senderId: String) {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 85) }.getOrNull()
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 900)
        runCatching {
            val effect = VibrationEffect.createWaveform(
                longArrayOf(0L, 300L, 150L, 450L),
                -1
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)?.vibrate(effect)
            }
        }
        serviceScope.launch {
            delay(950L)
            tone?.release()
        }
        showPttMessage("ТРЕВОГА SOS • проверенный маяк от узла $senderId")
    }

    private fun startVoiceNoteOutboxRetry() {
        if (voiceNoteOutboxRetryJob?.isActive == true) return
        voiceNoteOutboxRetryJob = serviceScope.launch(Dispatchers.IO) {
            var retryDelayMillis = 5_000L
            while (true) {
                val pending = try {
                    voiceNotePacketStore.pendingPackets()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }

                if (pending.isEmpty()) {
                    kotlinx.coroutines.delay(30_000L)
                    continue
                }

                var acceptedCount = 0
                for (packet in pending) {
                    val accepted = try {
                        transportManager.send(
                            packet,
                            retryPreviouslyAcceptedPacket = true
                        )
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (!accepted) break

                    try {
                        voiceNotePacketStore.markTransportAccepted(packet.packetId)
                        acceptedCount++
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Leave it pending. A later retry is safe because receivers deduplicate packet IDs.
                        break
                    }
                }
                retryDelayMillis = if (acceptedCount > 0) {
                    5_000L
                } else {
                    (retryDelayMillis * 2L).coerceAtMost(60_000L)
                }
                kotlinx.coroutines.delay(retryDelayMillis)
            }
        }
    }

    /**
     * Retries encrypted text/photo packets committed to Room before their first send.
     * Packet IDs are preserved so receiver-side replay protection makes retries idempotent.
     */
    private fun startOutgoingOutboxRetry() {
        if (outgoingOutboxRetryJob?.isActive == true) return
        outgoingOutboxRetryJob = serviceScope.launch(Dispatchers.IO) {
            // Give the initiating ViewModel's immediate send attempt time to finish;
            // this worker is the restart/offline fallback, not a competing first sender.
            kotlinx.coroutines.delay(10_000L)
            var retryDelayMillis = 5_000L
            while (true) {
                val pending = try {
                    chatMessageDao.getPendingOutgoingPackets(64)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }

                if (pending.isEmpty()) {
                    kotlinx.coroutines.delay(5_000L)
                    continue
                }

                var acceptedCount = 0
                for (row in pending) {
                    val packet = try {
                        MeshPacketCodec.decode(row.encodedPacket).also {
                            require(it.packetId.toString() == row.packetId)
                            require(it.payloadType == MeshPayloadType.TEXT || it.payloadType == MeshPayloadType.IMAGE_WEBP)
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        runCatching { chatMessageDao.markOutgoingPacketCorrupt(row.packetId) }
                        continue
                    }

                    val accepted = try {
                        transportManager.send(packet, retryPreviouslyAcceptedPacket = true)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (!accepted) break

                    try {
                        chatMessageDao.markOutgoingPacketAccepted(row.packetId)
                        acceptedCount++
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the row pending; a later retry is safe for the same packet ID.
                        break
                    }
                }
                retryDelayMillis = if (acceptedCount > 0) {
                    5_000L
                } else {
                    (retryDelayMillis * 2L).coerceAtMost(60_000L)
                }
                kotlinx.coroutines.delay(retryDelayMillis)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { groupLocationTracker.stop() }
        batteryGuardReceiver?.let { receiver -> runCatching { unregisterReceiver(receiver) } }
        batteryGuardReceiver = null
        serviceRunning = false
        microphoneForegroundActive = false
        hardwarePttTimeoutJob?.cancel()
        hardwarePttJob?.cancel()
        wakeLockRenewalJob?.cancel()
        wakeLockObserverJob?.cancel()
        notificationJob?.cancel()
        incomingSosAlertJob?.cancel()
        batteryBeaconRetryJob?.cancel()
        runCatching { mediaSession?.isActive = false }
        runCatching { mediaSession?.release() }
        mediaSession = null
        releaseAudioWakeLock()
        runCatching { audioRouteManager.stop() }
        serviceScope.cancel()
        systemMonitor.stop()
        super.onDestroy()
    }

    private fun createMediaSession() {
        val session = MediaSession(this, "VolnaMesh PTT")
        session.setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        session.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                val event = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                } ?: return false
                return hardwarePttController.handleKeyEvent(
                    event.keyCode,
                    event.action,
                    event.repeatCount
                )
            }
        })
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE)
                .setState(PlaybackState.STATE_PAUSED, 0L, 0f)
                .build()
        )
        session.isActive = true
        mediaSession = session
    }

    private fun observeHardwarePttEvents() {
        if (hardwarePttJob?.isActive == true) return
        hardwarePttJob = serviceScope.launch {
            hardwarePttController.events.collect { event ->
                when (event.action) {
                    PttKeyAction.START -> startHardwarePtt()
                    PttKeyAction.STOP -> stopHardwarePtt()
                }
            }
        }
    }

    private suspend fun startHardwarePtt() {
        if (hardwarePttActive || pttAudioRecorder.isRecording.value) return
        if (!microphoneForegroundEnabled || !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            showPttMessage("Для аппаратной тангенты откройте ВолнаMesh и разрешите доступ к микрофону.")
            return
        }
        if (transportManager.effectivePowerProfile.value.effective == PowerProfile.SURVIVAL) {
            showPttMessage("Режим «Выживание»: исходящая PTT-передача отключена. SOS и приём доступны.")
            return
        }

        hardwarePttActive = true
        val started = runCatching {
            pttAudioRecorder.startPushToTalk(pttChannelStore.channelId.value)
        }.onFailure {
            showPttMessage(it.message ?: "Не удалось запустить аппаратную тангенту.")
        }.getOrDefault(false)

        if (!started) {
            hardwarePttActive = false
            return
        }
        vibratePttStart()
        hardwarePttTimeoutJob?.cancel()
        hardwarePttTimeoutJob = serviceScope.launch {
            delay(MAX_HARDWARE_PTT_DURATION_MILLIS)
            if (hardwarePttActive) hardwarePttController.releaseActivePress()
        }
    }

    private suspend fun stopHardwarePtt() {
        if (!hardwarePttActive) return
        hardwarePttActive = false
        hardwarePttTimeoutJob?.cancel()
        hardwarePttTimeoutJob = null
        runCatching { pttAudioRecorder.stop(downgradeForegroundService = false) }
            .onFailure { showPttMessage(it.message ?: "Не удалось завершить аппаратную тангенту.") }
    }

    private fun observeAudioWakeLock() {
        if (wakeLockObserverJob?.isActive == true) return
        val powerManager = getSystemService(PowerManager::class.java) ?: return
        audioWakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "${packageName}:VolnaMeshAudio"
        ).apply { setReferenceCounted(false) }

        wakeLockObserverJob = serviceScope.launch {
            combine(pttAudioRecorder.isRecording, pttAudioPlayer.isPlaying) { recording, playing ->
                recording || playing
            }.distinctUntilChanged().collect { active ->
                if (active) {
                    startWakeLockRenewal()
                } else {
                    wakeLockRenewalJob?.cancel()
                    wakeLockRenewalJob = null
                    releaseAudioWakeLock()
                }
            }
        }
    }

    private fun startWakeLockRenewal() {
        if (wakeLockRenewalJob?.isActive == true) return
        wakeLockRenewalJob = serviceScope.launch {
            try {
                while (pttAudioRecorder.isRecording.value || pttAudioPlayer.isPlaying.value) {
                    val lock = audioWakeLock ?: break
                    if (lock.isHeld) runCatching { lock.release() }
                    runCatching { lock.acquire(AUDIO_WAKE_LOCK_TIMEOUT_MILLIS) }
                    delay(AUDIO_WAKE_LOCK_RENEW_INTERVAL_MILLIS)
                }
            } finally {
                releaseAudioWakeLock()
            }
        }
    }

    @Synchronized
    private fun releaseAudioWakeLock() {
        val lock = audioWakeLock ?: return
        if (runCatching { lock.isHeld }.getOrDefault(false)) {
            runCatching { lock.release() }
        }
    }

    private fun vibratePttStart() {
        runCatching {
            val effect = VibrationEffect.createOneShot(25L, VibrationEffect.DEFAULT_AMPLITUDE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)?.vibrate(effect)
            }
        }
    }

    private fun showPttMessage(message: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wave)
            .setContentTitle("ВолнаMesh")
            .setContentText(message)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                0,
                "Остановить",
                PendingIntent.getService(
                    this,
                    REQUEST_STOP_SERVICE,
                    createStopIntent(this),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun observeNotificationState() {
        if (notificationJob?.isActive == true) return
        notificationJob = serviceScope.launch {
            combine(
                bleTransport.peerCount,
                transportManager.networkMode
            ) { peerCount, mode -> peerCount to mode }
                .collect { (peerCount, mode) ->
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, buildNotification(peerCount, mode))
                }
        }
    }

    private fun buildNotification(
        peerCount: Int,
        networkMode: NetworkMode
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopServiceIntent = PendingIntent.getService(
            this,
            REQUEST_STOP_SERVICE,
            createStopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val modeLabel = if (networkMode == NetworkMode.ONLINE_HYBRID) {
            "Онлайн + Mesh"
        } else {
            "Автономный эфир: BLE/Wi-Fi"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wave)
            .setContentTitle("ВолнаMesh")
            .setContentText("Эфир активен • Рядом: $peerCount узлов • $modeLabel")
            .setContentIntent(openAppIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Остановить", stopServiceIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "ВолнаMesh — фоновая связь",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Постоянное уведомление о работе фоновой службы ВолнаMesh"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    companion object {
        @Volatile private var serviceRunning = false
        @Volatile private var microphoneForegroundActive = false
        val isRunning: Boolean get() = serviceRunning
        val isMicrophoneForegroundEnabled: Boolean get() = microphoneForegroundActive

        private const val CHANNEL_ID = "volnamesh_active_radio"
        private const val NOTIFICATION_ID = 4101
        private const val REQUEST_OPEN_APP = 4102
        private const val REQUEST_STOP_SERVICE = 4103
        private const val ACTION_START = "com.volnamesh.app.action.START_MESH_SERVICE"
        private const val ACTION_STOP = "com.volnamesh.app.action.STOP_MESH_SERVICE"
        private const val ACTION_STOP_LOCATION = "com.volnamesh.app.action.STOP_LOCATION_SHARING"
        private const val ACTION_STOP_BATTERY_LOCATION = "com.volnamesh.app.action.STOP_BATTERY_LOCATION"
        private const val ACTION_CHECK_BATTERY = "com.volnamesh.app.action.CHECK_BATTERY"
        private const val EXTRA_MICROPHONE = "include_microphone"
        private const val EXTRA_LOCATION = "include_location"
        private const val EXTRA_BATTERY_LOCATION = "include_battery_location"
        private const val MAX_HARDWARE_PTT_DURATION_MILLIS = 120_000L
        private const val AUDIO_WAKE_LOCK_TIMEOUT_MILLIS = 5 * 60 * 1_000L
        private const val AUDIO_WAKE_LOCK_RENEW_INTERVAL_MILLIS = 2 * 60 * 1_000L
        private const val MAX_BATTERY_BEACON_LOCATION_AGE_MILLIS = 5 * 60 * 1_000L
        private const val BATTERY_BEACON_RETRY_INTERVAL_MILLIS = 60_000L
        private const val SOS_ALERT_MAX_AGE_MILLIS = 5 * 60 * 1_000L
        private const val SOS_ALERT_FUTURE_TOLERANCE_MILLIS = 30_000L
        private const val SOS_ALERT_DEDUPLICATION_MILLIS = 30_000L
        private const val INCOMING_SOS_RETRY_INTERVAL_MILLIS = 1_000L
        private const val INCOMING_SOS_BATCH_SIZE = 128
        private const val AUTO_BATTERY_BEACON_PREFIX = "⚠️ АВТО-МАЯК РАЗРЯДА:"

        fun createStartIntent(
            context: Context,
            includeMicrophone: Boolean = false,
            includeLocation: Boolean = false,
            includeBatteryLocation: Boolean = false
        ): Intent =
            Intent(context, MeshForegroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MICROPHONE, includeMicrophone)
                .putExtra(EXTRA_LOCATION, includeLocation)
                .putExtra(EXTRA_BATTERY_LOCATION, includeBatteryLocation)

        fun createStopLocationIntent(context: Context): Intent =
            Intent(context, MeshForegroundService::class.java).setAction(ACTION_STOP_LOCATION)

        fun createStopBatteryLocationIntent(context: Context): Intent =
            Intent(context, MeshForegroundService::class.java).setAction(ACTION_STOP_BATTERY_LOCATION)

        fun createCheckBatteryIntent(context: Context): Intent =
            Intent(context, MeshForegroundService::class.java).setAction(ACTION_CHECK_BATTERY)

        fun createStopIntent(context: Context): Intent =
            Intent(context, MeshForegroundService::class.java).setAction(ACTION_STOP)
    }
}
