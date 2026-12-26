package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.MailBox
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class MailPageTest {
    private val file = Files.createTempFile("mailpage", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val owner = UUID.randomUUID()

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun add(index: Int, player: UUID = owner, collected: Boolean = false) {
        MailBox.insert {
            it[playerUuid] = player.toString()
            it[playerName] = "Player"
            it[itemData] = index.toString()
            it[reason] = "Purchase"
            it[isCollected] = collected
        }
    }

    @Test
    fun restoresOnlyVisibleMailAndClampsAfterCollection() {
        transaction(db) {
            SchemaUtils.create(MailBox)
            add(-1, UUID.randomUUID())
            add(-2, collected = true)
            repeat(25) { add(it) }
            var calls = 0
            fun page(index: Int) = mailPage(owner, index, 12) { calls++; it[MailBox.itemData].toInt() }
            val before = statementCount
            assertEquals((12..23).toList(), page(1).items)
            assertEquals(12, calls)
            assertEquals(2, statementCount - before)
            assertEquals(listOf(24), page(Int.MAX_VALUE).items)
            MailBox.update({ MailBox.itemData eq "24" }) { it[isCollected] = true }
            assertEquals(1, page(2).current)
            assertEquals(0, page(-1).current)
        }
    }

    @Test
    fun distinguishesEmptyMailboxFromUnreadableItems() {
        transaction(db) {
            SchemaUtils.create(MailBox)
            assertEquals(MailPage(emptyList<String>(), 0, 0, 0), mailPage(owner, 4, 12) { "item" })
            add(1)
            assertEquals(1, mailPage<String>(owner, 0, 12) { null }.unreadable)
        }
    }
}
