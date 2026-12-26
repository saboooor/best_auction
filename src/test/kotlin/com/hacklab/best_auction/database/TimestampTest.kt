package com.hacklab.best_auction.database

import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.test.*

class TimestampTest {
    private val file = Files.createTempFile("dates", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    @Test
    fun existingDatabaseDefaultDoesNotOverrideInsertionTime() {
        transaction(db) {
            exec("""
                CREATE TABLE mailbox (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, player_uuid TEXT, player_name TEXT,
                    item_data TEXT, reason TEXT, is_collected BOOLEAN DEFAULT 0,
                    created_at TEXT NOT NULL DEFAULT '2001-02-03 04:05:06.000'
                )
            """.trimIndent())
            val before = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)
            MailBox.insert {
                it[playerUuid] = "uuid"
                it[playerName] = "Player"
                it[itemData] = "data"
                it[reason] = "Purchase"
            }
            val created = MailBox.selectAll().single()[MailBox.createdAt]
            assertTrue(created >= before, "Unexpected creation time $created")
        }
    }

    @Test
    fun explicitTimesArePreserved() {
        transaction(db) {
            SchemaUtils.create(CloudSyncStatus)
            val previous = LocalDateTime.of(2022, 6, 1, 12, 30)
            CloudSyncStatus.insert {
                it[serverId] = "server"
                it[syncType] = "full"
                it[lastSyncAt] = previous
                it[createdAt] = previous
            }
            assertEquals(previous, CloudSyncStatus.selectAll().single()[CloudSyncStatus.createdAt])
        }
    }
}
