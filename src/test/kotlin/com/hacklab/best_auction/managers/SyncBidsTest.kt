package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.*

class SyncBidsTest {
    private val file = Files.createTempFile("sync-bids", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val now = LocalDateTime.of(2026, 6, 1, 12, 30)

    @BeforeTest
    fun setup() {
        transaction(db) { SchemaUtils.create(AuctionItems, Bids) }
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun listing(active: Boolean = true, sold: Boolean = false) = AuctionItems.insertAndGetId {
        it[sellerUuid] = "seller"
        it[sellerName] = "Seller"
        it[itemData] = "data"
        it[category] = "FOOD"
        it[startPrice] = 10
        it[currentPrice] = 60
        it[listingFee] = 1
        it[expiresAt] = now.plusDays(1)
        it[isActive] = active
        it[isSold] = sold
    }.value

    private fun bid(id: Int, amount: Long, time: LocalDateTime = now) {
        Bids.insert {
            it[auctionItem] = id
            it[bidderUuid] = "uuid-$amount"
            it[bidderName] = "Player$amount"
            it[bidAmount] = amount
            it[createdAt] = time
        }
    }

    @Test
    fun snapshotOmitsListingsAndBidsAtTheDeadlineBeforeTheNextSettlementRun() {
        transaction(db) {
            bid(listing(), 20)
            AuctionItems.update { it[expiresAt] = now }
            val open = listing()
            bid(open, 40)
            assertEquals(setOf(open), activeSyncBids(true, now).keys)
            val before = statementCount
            val (row, bids) = activeSyncAuctions(true, now).single()
            assertEquals(2, statementCount - before)
            assertEquals(open, row[AuctionItems.id].value)
            assertEquals(40L, bids.single().bidAmount)
            val withoutBids = statementCount
            assertTrue(activeSyncAuctions(false, now).single().second.isEmpty())
            assertEquals(1, statementCount - withoutBids)
            assertEquals(2, activeSyncAuctions(true, now.minusSeconds(1)).size)
        }
    }

    @Test
    fun oneStatementForHundredsOfAuctionsAndNoneWhenDisabled() {
        transaction(db) {
            repeat(250) { bid(listing(), 30) }
            val before = statementCount
            assertTrue(activeSyncBids(false, now).isEmpty())
            assertEquals(before, statementCount)
            assertEquals(250, activeSyncBids(true, now).size)
            assertEquals(1, statementCount - before)
        }
    }

    @Test
    fun groupsOnlyLiveBidsInTimeOrderWithStableTies() {
        transaction(db) {
            val a = listing()
            val b = listing()
            val empty = listing()
            bid(a, 50, now.plusMinutes(1))
            bid(a, 30)
            bid(b, 20)
            bid(a, 40)
            bid(listing(active = false), 60)
            bid(listing(sold = true), 70)
            val bids = activeSyncBids(true, now)
            assertEquals(setOf(a, b), bids.keys)
            assertTrue(bids[empty].orEmpty().isEmpty())
            assertEquals(listOf(30L, 40L, 50L), bids.getValue(a).map { it.bidAmount })
            val player = bids.getValue(b).single()
            assertEquals("uuid-20", player.bidderUuid)
            assertEquals("Player20", player.bidderName)
            assertEquals("2026-06-01T12:30:00", player.createdAt)
        }
    }
}
