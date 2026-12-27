package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import org.jetbrains.exposed.sql.insertAndGetId
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.util.UUID

internal data class NewListing(
    val seller: UUID,
    val name: String,
    val data: String,
    val quantity: Int,
    val category: String,
    val price: Long,
    val buyout: Long?,
    val fee: Long,
    val created: LocalDateTime,
    val expires: LocalDateTime
) {
    /** A rejected fee must leave neither a listing nor a charge. */
    fun save(stillHeld: () -> Boolean = { true }, charge: (Long) -> Boolean): Int? {
        require(data.isNotBlank()) { "Item serialization failed" }
        return transaction {
            repetitionAttempts = 1 // Do not replay external economy calls.
            val listing = AuctionItems.insertAndGetId {
                it[sellerUuid] = seller.toString()
                it[sellerName] = name
                it[itemData] = data
                it[AuctionItems.quantity] = this@NewListing.quantity
                it[AuctionItems.category] = this@NewListing.category
                it[startPrice] = price
                it[buyoutPrice] = buyout
                it[currentPrice] = price
                it[listingFee] = fee
                it[createdAt] = created
                it[expiresAt] = expires
            }
            if (fee > 0 && !charge(fee)) {
                rollback()
                return@transaction null
            }
            // A provider callback can switch hotbar slots or replace the original stack.
            check(stillHeld()) { "Listing item changed while charging the fee" }
            listing.value
        }
    }
}
