package com.volnamesh.app.di

import android.content.Context
import androidx.room.Room
import com.volnamesh.app.data.chat.ChatMessageDao
import com.volnamesh.app.data.chat.PacketReplayDao
import com.volnamesh.app.data.chat.VolnaDatabase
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
    fun provideChatMessageDao(database: VolnaDatabase): ChatMessageDao =
        database.chatMessageDao()

    @Provides
    fun providePacketReplayDao(database: VolnaDatabase): PacketReplayDao =
        database.packetReplayDao()
}
