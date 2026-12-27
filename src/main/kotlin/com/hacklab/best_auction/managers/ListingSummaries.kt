package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

private fun SqlExpressionBuilder.activeListing() =
    AuctionItems.isActive and not(AuctionItems.isSold) and (AuctionItems.itemData neq "")

internal fun Transaction.activeCategories(): Set<String> =
    AuctionItems.slice(AuctionItems.category)
        .select { activeListing() }
        .withDistinct()
        .mapTo(mutableSetOf()) { it[AuctionItems.category] }

internal fun activeListingCount(seller: UUID): Long = transaction {
    AuctionItems.select { activeListing() and (AuctionItems.sellerUuid eq seller.toString()) }.count()
}
