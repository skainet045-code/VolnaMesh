package com.volnamesh.app

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.BackoffPolicy
import com.volnamesh.app.core.nostr.NostrRelayPool
import com.volnamesh.app.core.nostr.NostrEventIngestor
import com.volnamesh.app.core.nostr.NostrOutboxWorker
import dagger.hilt.android.HiltAndroidApp
import java.util.concurrent.TimeUnit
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
        scheduleNostrOutbox()
    }

    private fun scheduleNostrOutbox() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val immediate = OneTimeWorkRequestBuilder<NostrOutboxWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val periodic = PeriodicWorkRequestBuilder<NostrOutboxWorker>(
            15, TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val workManager = WorkManager.getInstance(this)
        workManager.enqueueUniqueWork(
            NOSTR_OUTBOX_IMMEDIATE,
            ExistingWorkPolicy.KEEP,
            immediate
        )
        workManager.enqueueUniquePeriodicWork(
            NOSTR_OUTBOX_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            periodic
        )
    }

    private companion object {
        const val NOSTR_OUTBOX_IMMEDIATE = "nostr-outbox-immediate"
        const val NOSTR_OUTBOX_PERIODIC = "nostr-outbox-periodic"
    }
}
