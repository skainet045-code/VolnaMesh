package com.volnamesh.app.data.chat

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.volnamesh.app.domain.mesh.MeshPacketCodec

@Database(
    entities = [ChatMessageEntity::class, PacketReplayEntity::class, IncomingPacketEntity::class],
    version = 4,
    exportSchema = false
)
abstract class VolnaDatabase : RoomDatabase() {
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun packetReplayDao(): PacketReplayDao

    companion object {
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE `incoming_packets` ADD COLUMN `payloadType` INTEGER NOT NULL DEFAULT 0"
                )
                // Backfill pending rows created by v3 so SOS recovery can select them
                // without scanning unrelated inbox entries.
                val backfill = mutableListOf<Pair<String, Int>>()
                database.query(
                    "SELECT `packetId`, `encodedPacket` FROM `incoming_packets` WHERE `payloadType` = 0"
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val packetId = cursor.getString(0)
                        val payloadType = runCatching {
                            MeshPacketCodec.decode(cursor.getBlob(1)).payloadType.wireValue
                        }.getOrDefault(0)
                        backfill += packetId to payloadType
                    }
                }
                backfill.forEach { (packetId, payloadType) ->
                    database.execSQL(
                        "UPDATE `incoming_packets` SET `payloadType` = ? WHERE `packetId` = ?",
                        arrayOf(payloadType, packetId)
                    )
                }
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `incoming_packets` (
                        `packetId` TEXT NOT NULL,
                        `ingress` TEXT NOT NULL,
                        `receivedAtEpochMillis` INTEGER NOT NULL,
                        `encodedPacket` BLOB NOT NULL,
                        `processed` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`packetId`)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_incoming_packets_receivedAtEpochMillis` " +
                        "ON `incoming_packets` (`receivedAtEpochMillis`)"
                )
            }
        }

        /**
         * Preserve the existing encrypted chat table while introducing the replay cache.
         * This migration intentionally adds only a new table and index.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `packet_replay` (
                        `fingerprint` TEXT NOT NULL,
                        `lastSeenEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`fingerprint`)
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_packet_replay_lastSeenEpochMillis` " +
                        "ON `packet_replay` (`lastSeenEpochMillis`)"
                )
            }
        }
    }
}
