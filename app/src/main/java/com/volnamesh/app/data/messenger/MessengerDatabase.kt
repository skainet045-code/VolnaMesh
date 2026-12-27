package com.volnamesh.app.data.messenger

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Physically separate Room file for the internet messenger.
 * It must never share Mesh/Radio entities or database migrations.
 */
@Database(
    entities = [MessengerEventEntity::class],
    version = 1,
    exportSchema = false
)
abstract class MessengerDatabase : RoomDatabase() {
    abstract fun messengerEventDao(): MessengerEventDao
}
