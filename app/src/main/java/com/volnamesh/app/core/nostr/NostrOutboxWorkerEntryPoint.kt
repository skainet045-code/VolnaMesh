package com.volnamesh.app.core.nostr

import com.volnamesh.app.data.messenger.MessengerEventDao
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface NostrOutboxWorkerEntryPoint {
    fun messengerEventDao(): MessengerEventDao
    fun nostrRelayPool(): NostrRelayPool
}
