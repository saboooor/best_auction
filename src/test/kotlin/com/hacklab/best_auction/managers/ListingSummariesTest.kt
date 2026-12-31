package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class ListingSummariesTest {
    private val file = Files.createTempFile("summaries", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val seller = UUID.randomUUID()

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun listing(categoryName: String, owner: UUID = seller, active: Boolean = true,
                        sold: Boolean = false, data: String = "serialized") {
        AuctionItems.insert {
            it[sellerUuid] = owner.toString()
            it[sellerName] = "Seller"
            it[itemData] = data
            it[category] = categoryName
            it[startPrice] = 20
            it[currentPrice] = 20
            it[listingFee] = 1
            it[expiresAt] = LocalDateTime.now().plusDays(1)
            it[isActive] = active
            it[isSold] = sold
        }
    }

    @Test
    fun expiredListingsAwaitingDeliveryDoNotOccupyASlotOrAdvertiseACategory() {
        TransactionManager.defaultDatabase = db
        transaction {
            SchemaUtils.create(AuctionItems)
            listing("FOOD")
            AuctionItems.update { it[expiresAt] = LocalDateTime.now().minusMinutes(1) }
            listing("BLOCKS")
            assertEquals(setOf("BLOCKS"), activeCategories())
            assertEquals(1L, activeListingCount(seller))
            assertEquals(1, expiredAuctionIds(LocalDateTime.now()).size)
        }
    }

    @Test
    fun summaryQueriesPreserveLegacyCategoriesAndCountOnlyActiveSellerRows() {
        TransactionManager.defaultDatabase = db
        transaction(db) {
            SchemaUtils.create(AuctionItems)
            assertTrue(activeCategories().isEmpty())
            assertEquals(0L, activeListingCount(seller))
            repeat(40) { listing("FOOD") }
            listing("BUILDING_BLOCKS", UUID.randomUUID())
            listing("COMBAT", active = false)
            listing("TOOLS", sold = true)
            listing("OTHERS", data = "")
            val before = statementCount
            assertEquals(setOf("FOOD", "BUILDING_BLOCKS"), activeCategories())
            assertEquals(40L, activeListingCount(seller))
            assertEquals(2, statementCount - before)
        }
    }
}
