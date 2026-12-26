package com.volnamesh.app.data.chat

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [ChatMessageEntity::class],
    version = 1,
    exportSchema = false
)
abstract class VolnaDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
}
