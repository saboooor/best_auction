package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class PlayerBidsQueryTest {
    private val file = Files.createTempFile("bids", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val bidder = UUID.randomUUID()
    private val now = LocalDateTime.now()

    @BeforeTest
    fun setup() {
        transaction(db) { SchemaUtils.create(AuctionItems, Bids) }
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun listing(created: LocalDateTime = now, active: Boolean = true, sold: Boolean = false) =
        AuctionItems.insertAndGetId {
            it[sellerUuid] = "seller"
            it[sellerName] = "Seller"
            it[itemData] = "data"
            it[category] = "FOOD"
            it[startPrice] = 20
            it[currentPrice] = 60
            it[listingFee] = 1
            it[createdAt] = created
            it[expiresAt] = now.plusDays(1)
            it[isActive] = active
            it[isSold] = sold
        }.value

    private fun bid(auction: Int, amount: Long, player: UUID = bidder) {
        Bids.insert {
            it[auctionItem] = auction
            it[bidderUuid] = player.toString()
            it[bidderName] = "Bidder"
            it[bidAmount] = amount
            it[createdAt] = now
        }
    }

    @Test
    fun expiredBidsAreHiddenUntilSettlementWithoutReleasingTheFunds() {
        transaction(db) {
            bid(listing(), 30)
            AuctionItems.update { it[expiresAt] = now.minusMinutes(1) }
            val open = listing()
            bid(open, 40)
            assertEquals(listOf(open), playerBidRows(bidder).map { it[AuctionItems.id].value })
            assertEquals(2L, Bids.selectAll().count())
        }
    }

    @Test
    fun oneQueryRegardlessOfUnrelatedListingCount() {
        transaction(db) {
            val target = listing()
            bid(target, 30)
            repeat(250) { listing() }
            val before = statementCount
            val rows = playerBidRows(bidder)
            assertEquals(1, statementCount - before)
            assertEquals(target, rows.single()[AuctionItems.id].value)
        }
    }

    @Test
    fun returnsLatestPlayerBidPerActiveAuctionInListingOrder() {
        transaction(db) {
            val recent = listing()
            val old = listing(now.minusDays(1))
            bid(old, 40)
            bid(recent, 30)
            bid(recent, 50)
            bid(recent, 60, UUID.randomUUID())
            bid(listing(sold = true), 55)
            bid(listing(active = false), 65)
            val rows = playerBidRows(bidder)
            assertEquals(listOf(recent, old), rows.map { it[AuctionItems.id].value })
            assertEquals(listOf(50L, 40L), rows.map { it[Bids.bidAmount] })
            assertTrue(playerBidRows(UUID.randomUUID()).isEmpty())
        }
    }
}
