package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.*

class BidEscrowTest {
    private val file = Files.createTempFile("escrow", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val itemId = transaction(db) {
        SchemaUtils.create(AuctionItems, Bids)
        AuctionItems.insertAndGetId {
            it[sellerUuid] = "seller"
            it[sellerName] = "Seller"
            it[itemData] = "item"
            it[category] = "FOOD"
            it[startPrice] = 20
            it[currentPrice] = 20
            it[listingFee] = 0
            it[expiresAt] = LocalDateTime.now().plusDays(1)
        }.value
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun price() = transaction(db) { AuctionItems.selectAll().single()[AuctionItems.currentPrice] }

    @Test
    fun raisesOnlyChargeTheDifferenceEvenWhenOutbid() {
        val debits = mutableListOf<Long>()
        transaction(db) {
            replaceBid(itemId, "a", "A", 25) { debits.add(it) }
            replaceBid(itemId, "b", "B", 30) { debits.add(it) }
            replaceBid(itemId, "a", "A", 35) { debits.add(it) }
            assertEquals(2L, Bids.selectAll().count())
        }
        assertEquals(listOf(25L, 30L, 10L), debits)
        assertEquals(35L, price())
    }

    @Test
    fun failedRaisePreservesTheBidAndPrice() {
        transaction(db) { replaceBid(itemId, "a", "A", 25) { true } }
        assertFalse(transaction(db) { replaceBid(itemId, "a", "A", 30) { false } })
        assertEquals(25L, price())
        transaction(db) { assertEquals(25L, Bids.selectAll().single()[Bids.bidAmount]) }
    }

    @Test
    fun rejectedRefundKeepsTheBidAndSuccessfulRefundRestoresNextPrice() {
        transaction(db) {
            replaceBid(itemId, "a", "A", 25) { true }
            replaceBid(itemId, "b", "B", 30) { true }
        }
        assertFailsWith<IllegalStateException> {
            transaction(db) { refundBid(AuctionItems.selectAll().single(), "b") { false } }
        }
        assertEquals(30L, price())
        fun cancel(name: String) = transaction(db) { refundBid(AuctionItems.selectAll().single(), name) { true } }
        assertEquals(30L, cancel("b"))
        assertEquals(25L, price())
        assertNull(cancel("b"))
        assertEquals(25L, cancel("a"))
        assertEquals(20L, price())
    }

    @Test
    fun lateRollbackCompensatesOnlyTheConfirmedIncrease() {
        val restored = mutableListOf<Long>()
        var sent = false
        transaction(db) { replaceBid(itemId, "a", "A", 25, { restored.add(it) }) { true } }
        assertFailsWith<IllegalStateException> {
            transaction(db) {
                replaceBid(itemId, "a", "A", 40, { restored.add(it) }) { true }
                onBidOutcome(onCommit = { sent = true })
                error("later write failed")
            }
        }
        transaction(db) { replaceBid(itemId, "a", "A", 50, { restored.add(it) }) { false } }
        assertEquals(listOf(15L), restored)
        assertFalse(sent)
        assertEquals(25L, price())
    }

    @Test
    fun lateRollbackReversesAConfirmedRefundOnce() {
        val reversed = mutableListOf<Long>()
        transaction(db) { replaceBid(itemId, "a", "A", 25) { true } }
        transaction(db) {
            refundBid(AuctionItems.selectAll().single(), "a", { reversed.add(it) }) { true }
            rollback()
            rollback()
        }
        assertEquals(listOf(25L), reversed)
        assertEquals(25L, price())
        transaction(db) { assertEquals(25L, Bids.selectAll().single()[Bids.bidAmount]) }
    }

    @Test
    fun successRunsOnlyOnceAndCannotBeReversedByALaterRollback() {
        var sent = 0
        transaction(db) {
            replaceBid(itemId, "a", "A", 25, { fail("Already committed") }) { true }
            onBidOutcome(onCommit = { sent++ })
            assertEquals(0, sent)
            commit()
            rollback()
        }
        assertEquals(1, sent)
        assertEquals(25L, price())
    }
}
