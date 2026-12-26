package com.volnamesh.app.di

import android.content.Context
import androidx.room.Room
import com.volnamesh.app.data.chat.ChatMessageDao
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
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideChatMessageDao(database: VolnaDatabase): ChatMessageDao =
        database.chatMessageDao()
}
