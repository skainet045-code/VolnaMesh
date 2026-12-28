package com.volnamesh.app.data.chat

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.volnamesh.app.domain.mesh.MeshPacket
import com.volnamesh.app.domain.mesh.MeshPacketCodec
import com.volnamesh.app.domain.mesh.MeshPayloadType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class VolnaDatabaseMigrationTest {
    @Test
    fun migration3To4BackfillsPendingSosPayloadTypes() {
        val context = RuntimeEnvironment.getApplication()
        val databaseName = "volnamesh-migration-test.db"
        context.deleteDatabase(databaseName)
        val packet = MeshPacket(
            packetId = UUID.randomUUID(),
            senderId = "0123456789abcdef",
            channelId = 7,
            payloadType = MeshPayloadType.SOS_BEACON_TEXT,
            timestampEpochMillis = 1_000L,
            nonce = ByteArray(12) { 4 },
            encryptedPayload = byteArrayOf(1, 2, 3)
        )
        val encoded = MeshPacketCodec.encode(packet)
        val helper: SupportSQLiteOpenHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `incoming_packets` (
                                `packetId` TEXT NOT NULL,
                                `ingress` TEXT NOT NULL,
                                `receivedAtEpochMillis` INTEGER NOT NULL,
                                `encodedPacket` BLOB NOT NULL,
                                `processed` INTEGER NOT NULL DEFAULT 0,
                                PRIMARY KEY(`packetId`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO `incoming_packets` " +
                                "(`packetId`, `ingress`, `receivedAtEpochMillis`, `encodedPacket`) " +
                                "VALUES (?, ?, ?, ?)",
                            arrayOf(packet.packetId.toString(), "BLE", 2_000L, encoded)
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        try {
            val database = helper.writableDatabase
            VolnaDatabase.MIGRATION_3_4.migrate(database)
            database.query(
                "SELECT `payloadType` FROM `incoming_packets` WHERE `packetId` = ?",
                arrayOf(packet.packetId.toString())
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(MeshPayloadType.SOS_BEACON_TEXT.wireValue, cursor.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(databaseName)
        }
    }
}
