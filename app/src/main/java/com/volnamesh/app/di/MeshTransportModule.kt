package com.volnamesh.app.di

import android.content.Context
import com.volnamesh.app.core.crypto.ChannelKeyDeriver
import com.volnamesh.app.data.identity.NodeIdentityStore
import com.volnamesh.app.data.transport.HybridTransportManager
import com.volnamesh.app.data.transport.ble.BleMeshTransport
import com.volnamesh.app.data.transport.classic.BluetoothClassicTransport
import com.volnamesh.app.data.transport.mqtt.InternetMqttTransport
import com.volnamesh.app.data.transport.wifidirect.WifiDirectTransport
import com.volnamesh.app.domain.mesh.MeshRouter
import com.volnamesh.app.domain.mesh.transport.MeshTransport
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MeshTransportModule {
    @Provides
    @Singleton
    fun provideMeshRouter(@ApplicationContext context: Context): MeshRouter =
        MeshRouter(NodeIdentityStore(context).getOrCreateNodeId())

    @Provides
    @Singleton
    fun provideHybridTransportManager(
        @ApplicationContext context: Context,
        router: MeshRouter
    ): HybridTransportManager {
        // Channel 1 is the initial open channel. UI-managed channel/key selection is added later.
        val channelKeys = mapOf(1 to ChannelKeyDeriver().deriveOpenChannel(1))
        val transports: List<MeshTransport> = listOf(
            BleMeshTransport(context),
            WifiDirectTransport(context),
            BluetoothClassicTransport(context),
            InternetMqttTransport(channelKeys)
        )
        return HybridTransportManager(
            context = context,
            transports = transports,
            router = router,
            bridgeEnabledInitially = true
        )
    }
}
