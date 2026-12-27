package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class ListingCancellationTest {
    private val file = Files.createTempFile("cancel", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val seller = UUID.randomUUID()
    private val auctionId = transaction(db) {
        SchemaUtils.create(AuctionItems, Bids, MailBox)
        AuctionItems.insertAndGetId {
            it[sellerUuid] = seller.toString()
            it[sellerName] = "Seller"
            it[itemData] = "original"
            it[category] = "FOOD"
            it[startPrice] = 10
            it[currentPrice] = 10
            it[listingFee] = 1
            it[expiresAt] = LocalDateTime.now().plusDays(1)
        }
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun cancel(player: UUID = seller, valid: Boolean = true) = transaction(db) {
        returnListing(AuctionItems.selectAll().single(), player) { valid }
    }

    @Test
    fun onlyOwnerCanReturnTheOriginalItemOnce() {
        assertEquals(Cancellation.UNAVAILABLE, cancel(UUID.randomUUID()))
        assertEquals(Cancellation.RETURNED, cancel())
        assertEquals(Cancellation.UNAVAILABLE, cancel())
        transaction(db) {
            val mail = MailBox.selectAll().single()
            assertEquals(seller.toString(), mail[MailBox.playerUuid])
            assertEquals("original", mail[MailBox.itemData])
        }
    }

    @Test
    fun unreadableItemStaysActive() {
        assertFailsWith<IllegalStateException> { cancel(valid = false) }
        transaction(db) {
            assertTrue(AuctionItems.selectAll().single()[AuctionItems.isActive])
            assertEquals(0L, MailBox.selectAll().count())
        }
    }

    @Test
    fun bidReceivedBeforeConfirmationBlocksCancellation() {
        transaction(db) {
            Bids.insert {
                it[auctionItem] = auctionId
                it[bidderUuid] = UUID.randomUUID().toString()
                it[bidderName] = "Bidder"
                it[bidAmount] = 20
            }
        }
        assertEquals(Cancellation.HAS_BIDS, cancel())
        transaction(db) {
            assertTrue(AuctionItems.selectAll().single()[AuctionItems.isActive])
            assertEquals(1L, Bids.selectAll().count())
            assertEquals(0L, MailBox.selectAll().count())
        }
    }
}
