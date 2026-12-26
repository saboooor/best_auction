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

class OutbidAlertTest {
    private val file = Files.createTempFile("outbid", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val leader = UUID.randomUUID()
    private val challenger = UUID.randomUUID()

    @BeforeTest
    fun setup() {
        transaction(db) { SchemaUtils.create(AuctionItems, Bids) }
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun listing() = AuctionItems.insertAndGetId {
        it[sellerUuid] = UUID.randomUUID().toString()
        it[sellerName] = "Seller"
        it[itemData] = "data"
        it[category] = "FOOD"
        it[startPrice] = 10
        it[currentPrice] = 20
        it[listingFee] = 1
        it[expiresAt] = LocalDateTime.now().plusDays(1)
    }.value

    private fun bid(auction: Int, owner: UUID, price: Long) {
        Bids.insert {
            it[auctionItem] = auction
            it[bidderUuid] = owner.toString()
            it[bidderName] = "Bidder"
            it[bidAmount] = price
        }
    }

    @Test
    fun onlyTheDisplacedLeaderIsSelected() {
        transaction(db) {
            val id = listing()
            bid(id, challenger, 15)
            bid(id, leader, 20)
            bid(listing(), UUID.randomUUID(), 20)
            assertEquals(leader, previousLeader(id, 20, challenger))
            assertNull(previousLeader(id, 20, leader))
            assertNull(previousLeader(listing(), 10, challenger))
        }
    }

    @Test
    fun alertIsSentOnceAfterCommit() {
        var alerts = 0
        transaction(db) {
            afterBidCommitted { alerts++ }
            assertEquals(0, alerts)
            commit()
            assertEquals(1, alerts)
        }
        assertEquals(1, alerts)
    }

    @Test
    fun neitherExplicitNorExceptionalRollbackSendsAnAlert() {
        var alerts = 0
        transaction(db) {
            afterBidCommitted { alerts++ }
            rollback()
        }
        assertFailsWith<IllegalStateException> {
            transaction(db) {
                afterBidCommitted { alerts++ }
                error("rejected bid")
            }
        }
        assertEquals(0, alerts)
    }
}
