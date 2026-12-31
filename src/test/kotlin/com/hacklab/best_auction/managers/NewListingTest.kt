package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class NewListingTest {
    private val file = Files.createTempFile("listings", ".db")
    private val database = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val now = LocalDateTime.now()
    private val listing = NewListing(UUID.randomUUID(), "Seller", "bytes", 4, "FOOD", 50, 90, 2, now, now.plusDays(1))

    @BeforeTest
    fun setUp() {
        TransactionManager.defaultDatabase = database
        transaction { SchemaUtils.create(AuctionItems) }
    }

    @AfterTest
    fun tearDown() {
        TransactionManager.closeAndUnregister(database)
        Files.delete(file)
    }

    @Test
    fun rejectedAndThrowingChargesLeaveNoListing() {
        assertNull(listing.save { false })
        assertFailsWith<IllegalStateException> { listing.save { error("Offline") } }
        transaction { assertEquals(0L, AuctionItems.selectAll().count()) }
    }

    @Test
    fun missingItemDataCannotChargeSeller() {
        assertFailsWith<IllegalArgumentException> { listing.copy(data = "").save { fail("Charged") } }
        transaction { assertEquals(0L, AuctionItems.selectAll().count()) }
    }

    @Test
    fun replacingTheStackDuringWithdrawalCannotCommitAListing() {
        var held = true
        assertFailsWith<IllegalStateException> {
            listing.save(stillHeld = { held }) {
                held = false
                true
            }
        }
        transaction { assertTrue(AuctionItems.selectAll().empty()) }
    }

    @Test
    fun aListingNeedsItsOwnCommitBeforeTheStackCanBeRemoved() {
        val fees = mutableListOf<Long>()
        transaction {
            assertFailsWith<IllegalStateException> { listing.save { fees.add(it) } }
            assertTrue(fees.isEmpty())
            assertTrue(AuctionItems.selectAll().empty())
        }
        assertNotNull(listing.save { true })
    }

    @Test
    fun successChargesOnceAndStoresOriginalItem() {
        val fees = mutableListOf<Long>()
        val auctionId = listing.save { fees.add(it) }
        assertEquals(listOf(2L), fees)
        transaction {
            val row = AuctionItems.selectAll().single()
            assertEquals(auctionId, row[AuctionItems.id].value)
            assertEquals("bytes", row[AuctionItems.itemData])
            assertEquals(4, row[AuctionItems.quantity])
            assertEquals(50L, row[AuctionItems.currentPrice])
        }
    }
}
