package com.volnamesh.app.core.crypto

import com.volnamesh.app.domain.mesh.MeshPacket
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKey

/**
 * Runtime key lookup for encrypted payloads.
 *
 * The default public-channel key is deliberately public and provides wire-format
 * compatibility only; it does not make the open channel confidential. Closed
 * channel keys are derived from a user passphrase and kept in memory for this run.
 * Long-term encrypted credential persistence is handled by NodeIdentityStore.
 */
interface ChannelKeyProvider {
    fun keyFor(channelId: Int): SecretKey?
}

class InMemoryChannelKeyProvider : ChannelKeyProvider {
    private val keys = ConcurrentHashMap<Int, SecretKey>()

    init {
        keys[PUBLIC_CHANNEL_ID] = ChannelKeyDerivation.derive(
            PUBLIC_CHANNEL_NAME,
            PUBLIC_CHANNEL_PASSPHRASE.toCharArray()
        )
    }

    override fun keyFor(channelId: Int): SecretKey? = keys[channelId]

    fun setPublicChannelKey(key: SecretKey) {
        keys[PUBLIC_CHANNEL_ID] = key
    }

    fun setClosedChannelPassphrase(
        channelId: Int,
        channelName: String,
        passphrase: CharArray
    ) {
        require(channelId in MeshPacket.MIN_CHANNEL_ID..MeshPacket.MAX_CHANNEL_ID)
        require(channelId != PUBLIC_CHANNEL_ID) {
            "The public channel must use its explicitly public key"
        }
        keys[channelId] = ChannelKeyDerivation.derive(channelName, passphrase)
        passphrase.fill('\u0000')
    }

    fun removeChannelKey(channelId: Int) {
        if (channelId != PUBLIC_CHANNEL_ID) keys.remove(channelId)
    }

    companion object {
        const val PUBLIC_CHANNEL_ID = 1
        private const val PUBLIC_CHANNEL_NAME = "volnamesh-public"
        private const val PUBLIC_CHANNEL_PASSPHRASE = "volnamesh-public-key-v1-is-not-secret"
    }
}
