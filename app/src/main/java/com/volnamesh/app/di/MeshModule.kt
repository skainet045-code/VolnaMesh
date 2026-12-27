package com.volnamesh.app.di

import android.content.Context
import com.volnamesh.app.core.crypto.ChannelKeyProvider
import com.volnamesh.app.core.crypto.InMemoryChannelKeyProvider
import com.volnamesh.app.core.crypto.MeshPacketEncryption
import com.volnamesh.app.core.crypto.MeshPayloadCipher
import com.volnamesh.app.core.identity.NodeIdentityStore
import com.volnamesh.app.core.settings.MqttIdentityStore
import com.volnamesh.app.core.identity.LocalProfileStore
import com.volnamesh.app.core.power.MeshSystemMonitor
import com.volnamesh.app.core.power.PowerProfileStore
import com.volnamesh.app.data.audio.PttAudioPlayer
import com.volnamesh.app.data.audio.PttAudioRecorder
import com.volnamesh.app.data.audio.RogerBeep
import com.volnamesh.app.data.chat.PacketReplayDao
import com.volnamesh.app.data.chat.ChatMessageDao
import com.volnamesh.app.data.chat.RoomVoiceNotePacketStore
import com.volnamesh.app.data.chat.VoiceNotePacketStore
import com.volnamesh.app.data.chat.RoomPacketReplayStore
import com.volnamesh.app.data.chat.RoomIncomingPacketReplayStore
import com.volnamesh.app.data.chat.VolnaDatabase
import com.volnamesh.app.domain.mesh.IncomingPacketReplayStore
import com.volnamesh.app.data.chat.RoomMeshPacketV2ReplayStore
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.data.transport.mqtt.InternetMqttTransport
import com.volnamesh.app.data.transport.wifi.WifiDirectTransport
import com.volnamesh.app.domain.audio.VoiceNoteReceiver
import com.volnamesh.app.domain.audio.VoiceNegotiationSessionStore
import com.volnamesh.app.domain.mesh.MeshRouter
import com.volnamesh.app.domain.mesh.PacketReplayStore
import com.volnamesh.app.domain.mesh.MeshPacketV2ReplayStore
import com.volnamesh.app.domain.transport.HybridTransportManager
import com.volnamesh.app.ui.screens.radar.CompassSensorManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MeshModule {
    @Provides
    @Singleton
    fun provideMqttIdentityStore(
        @ApplicationContext context: Context
    ): MqttIdentityStore = MqttIdentityStore(context)

    @Provides
    @Singleton
    fun provideNodeIdentityStore(
        @ApplicationContext context: Context
    ): NodeIdentityStore = NodeIdentityStore(context)

    @Provides
    @Singleton
    fun provideCompassSensorManager(
        @ApplicationContext context: Context
    ): CompassSensorManager = CompassSensorManager(context)

    @Provides
    @Singleton
    fun provideMeshPayloadCipher(): MeshPayloadCipher = MeshPayloadCipher()

    @Provides
    @Singleton
    fun provideMeshPacketEncryption(cipher: MeshPayloadCipher): MeshPacketEncryption =
        MeshPacketEncryption(cipher)

    @Provides
    @Singleton
    fun provideLocalProfileStore(
        @ApplicationContext context: Context
    ): LocalProfileStore = LocalProfileStore(context)

    @Provides
    @Singleton
    fun provideInMemoryChannelKeyProvider(
        profileStore: LocalProfileStore
    ): InMemoryChannelKeyProvider = InMemoryChannelKeyProvider(profileStore)

    @Provides
    @Singleton
    fun provideChannelKeyProvider(
        provider: InMemoryChannelKeyProvider
    ): ChannelKeyProvider = provider

    @Provides
    @Singleton
    fun provideVoiceNoteReceiver(): VoiceNoteReceiver = VoiceNoteReceiver()

    @Provides
    @Singleton
    fun provideVoiceNotePacketStore(dao: ChatMessageDao): VoiceNotePacketStore =
        RoomVoiceNotePacketStore(dao)

    @Provides
    @Singleton
    fun provideVoiceNegotiationSessionStore(): VoiceNegotiationSessionStore =
        VoiceNegotiationSessionStore()

    @Provides
    @Singleton
    fun providePacketReplayStore(dao: PacketReplayDao): PacketReplayStore =
        RoomPacketReplayStore(dao)

    @Provides
    @Singleton
    fun provideIncomingPacketReplayStore(database: VolnaDatabase): IncomingPacketReplayStore =
        RoomIncomingPacketReplayStore(database)

    @Provides
    @Singleton
    fun provideMeshPacketV2ReplayStore(dao: PacketReplayDao): MeshPacketV2ReplayStore =
        RoomMeshPacketV2ReplayStore(dao)

    @Provides
    @Singleton
    fun provideMeshRouter(
        replayStore: PacketReplayStore,
        incomingReplayStore: IncomingPacketReplayStore
    ): MeshRouter = MeshRouter(replayStore, incomingReplayStore)

    @Provides
    @Singleton
    fun provideBleMeshTransport(
        @ApplicationContext context: Context,
        identityStore: NodeIdentityStore
    ): BleMeshTransport = BleMeshTransport(
        context = context,
        nodeId = identityStore.getOrCreateNodeId(),
        identityStore = identityStore
    )

    @Provides
    @Singleton
    fun provideWifiDirectTransport(
        @ApplicationContext context: Context
    ): WifiDirectTransport = WifiDirectTransport(context)

    @Provides
    @Singleton
    fun provideInternetMqttTransport(
        identityStore: MqttIdentityStore,
        nodeIdentityStore: NodeIdentityStore
    ): InternetMqttTransport = InternetMqttTransport(
        identityStore = identityStore,
        initialNodeId = nodeIdentityStore.getOrCreateNodeId()
    )

    @Provides
    @Singleton
    fun provideMeshSystemMonitor(
        @ApplicationContext context: Context
    ): MeshSystemMonitor = MeshSystemMonitor(context)

    @Provides
    @Singleton
    fun provideHybridTransportManager(
        ble: BleMeshTransport,
        wifi: WifiDirectTransport,
        mqtt: InternetMqttTransport,
        router: MeshRouter,
        monitor: MeshSystemMonitor,
        powerProfileStore: PowerProfileStore,
        settingsStore: MqttIdentityStore
    ): HybridTransportManager = HybridTransportManager(
        transports = listOf(ble, wifi, mqtt),
        router = router,
        internetValidated = monitor.internetValidated,
        batteryStatus = monitor.batteryStatus,
        screenInteractive = monitor.screenInteractive,
        bridgeEnabledByDefault = true,
        selectedPowerProfile = powerProfileStore.selected,
        settingsStore = settingsStore
    )

    @Provides
    @Singleton
    fun provideRogerBeep(@ApplicationContext context: Context): RogerBeep =
        RogerBeep(context)

    @Provides
    @Singleton
    fun providePttAudioRecorder(
        @ApplicationContext context: Context,
        identityStore: NodeIdentityStore,
        channelKeys: ChannelKeyProvider,
        packetEncryption: MeshPacketEncryption,
        transportManager: HybridTransportManager,
        voiceNotePacketStore: VoiceNotePacketStore,
        rogerBeep: RogerBeep,
        voiceNegotiation: VoiceNegotiationSessionStore
    ): PttAudioRecorder = PttAudioRecorder(
        context = context,
        nodeId = identityStore.getOrCreateNodeId(),
        channelKeys = channelKeys,
        packetEncryption = packetEncryption,
        transportManager = transportManager,
        voiceNotePacketStore = voiceNotePacketStore,
        rogerBeep = rogerBeep,
        isHdVoiceNegotiated = voiceNegotiation::isOpusEnabled,
        negotiatedVoiceSessionId = voiceNegotiation::sessionIdFor,
        pttRecipientIdProvider = voiceNegotiation::recipientIdFor
    )

    @Provides
    @Singleton
    fun providePttAudioPlayer(
        @ApplicationContext context: Context,
        identityStore: NodeIdentityStore,
        channelKeys: ChannelKeyProvider,
        packetEncryption: MeshPacketEncryption,
        transportManager: HybridTransportManager,
        voiceNoteReceiver: VoiceNoteReceiver
    ): PttAudioPlayer = PttAudioPlayer(
        context = context,
        localNodeId = identityStore.getOrCreateNodeId(),
        channelKeys = channelKeys,
        packetEncryption = packetEncryption,
        transportManager = transportManager,
        voiceNoteReceiver = voiceNoteReceiver
    )
}
