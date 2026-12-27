package com.volnamesh.app

import android.app.Application
import com.volnamesh.app.core.nostr.NostrRelayPool
import com.volnamesh.app.core.nostr.NostrEventIngestor
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class VolnaMeshApp : Application() {
    @Inject
    lateinit var nostrRelayPool: NostrRelayPool

    @Inject
    lateinit var nostrEventIngestor: NostrEventIngestor

    override fun onCreate() {
        super.onCreate()
        // Internet messenger relay discovery is independent of the offline Mesh radio.
        nostrRelayPool.start()
        nostrEventIngestor.start()
    }
}
