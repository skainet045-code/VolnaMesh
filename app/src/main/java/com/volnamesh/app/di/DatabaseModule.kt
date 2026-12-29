package com.volnamesh.app.di

import android.content.Context
import androidx.room.Room
import com.volnamesh.app.core.nostr.LocalHistoryCipher
import com.volnamesh.app.core.nostr.NostrIdentityStore
import com.volnamesh.app.data.chat.ChatMessageDao
import com.volnamesh.app.data.chat.PacketReplayDao
import com.volnamesh.app.data.chat.VolnaDatabase
import com.volnamesh.app.data.messenger.MessengerDatabase
import com.volnamesh.app.data.messenger.MessengerEventDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideVolnaDatabase(@ApplicationContext context: Context): VolnaDatabase =
        Room.databaseBuilder(context, VolnaDatabase::class.java, "volnamesh.db")
            .addMigrations(VolnaDatabase.MIGRATION_1_2, VolnaDatabase.MIGRATION_2_3, VolnaDatabase.MIGRATION_3_4)
            .build()

    @Provides
    @Singleton
    fun provideMessengerDatabase(@ApplicationContext context: Context): MessengerDatabase =
        Room.databaseBuilder(context, MessengerDatabase::class.java, "volnamesh_messenger.db")
            .addMigrations(
                MessengerDatabase.MIGRATION_1_2,
                MessengerDatabase.MIGRATION_2_3,
                MessengerDatabase.MIGRATION_3_4,
                MessengerDatabase.MIGRATION_4_5,
                MessengerDatabase.MIGRATION_5_6,
                MessengerDatabase.MIGRATION_6_7,
                MessengerDatabase.MIGRATION_7_8,
                MessengerDatabase.MIGRATION_8_9,
                MessengerDatabase.MIGRATION_9_10,
                MessengerDatabase.MIGRATION_10_11
            )
            .build()

    @Provides
    fun provideLocalHistoryCipher(identityStore: NostrIdentityStore): LocalHistoryCipher = identityStore

    @Provides
    fun provideMessengerEventDao(database: MessengerDatabase): MessengerEventDao =
        database.messengerEventDao()

    @Provides
    fun provideChatMessageDao(database: VolnaDatabase): ChatMessageDao =
        database.chatMessageDao()

    @Provides
    fun providePacketReplayDao(database: VolnaDatabase): PacketReplayDao =
        database.packetReplayDao()
}
