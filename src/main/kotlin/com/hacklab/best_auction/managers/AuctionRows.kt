package com.hacklab.best_auction.managers

import com.hacklab.best_auction.data.AuctionItem
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import com.hacklab.best_auction.utils.ItemUtils
import org.bukkit.inventory.ItemStack
import org.jetbrains.exposed.sql.*
import java.time.LocalDateTime
import java.util.UUID

// Expired rows stay active until settlement has safely written the mail and credits.
internal fun SqlExpressionBuilder.openAuction(at: LocalDateTime = LocalDateTime.now()) =
    AuctionItems.isActive and not(AuctionItems.isSold) and (AuctionItems.expiresAt greater at)

internal fun Transaction.playerBidRows(player: UUID): List<ResultRow> {
    return (AuctionItems innerJoin Bids)
        .slice(AuctionItems.columns + Bids.bidAmount)
        .select {
            (Bids.bidderUuid eq player.toString()) and openAuction()
        }
        .orderBy(
            AuctionItems.createdAt to SortOrder.DESC, AuctionItems.id to SortOrder.DESC,
            Bids.createdAt to SortOrder.DESC, Bids.id to SortOrder.DESC
        )
        // Older databases can contain multiple rows from the same bidder.
        .distinctBy { it[AuctionItems.id] }
}

/** Do not advertise or deliver a partial stack from an older listing. */
internal fun ResultRow.restoreListingItem(
    restore: (String) -> ItemStack? = ItemUtils::deserializeItemStack
): ItemStack? = restore(this[AuctionItems.itemData])?.takeIf {
    !it.isEmpty && it.amount == this[AuctionItems.quantity]
}

internal fun ResultRow.toAuctionItem(
    playerBid: Long? = null,
    item: ItemStack? = restoreListingItem()
): AuctionItem? {
    if (item == null) return null
    return AuctionItem(
        id = this[AuctionItems.id].value,
        sellerUuid = UUID.fromString(this[AuctionItems.sellerUuid]),
        sellerName = this[AuctionItems.sellerName],
        itemStack = item,
        startPrice = this[AuctionItems.startPrice],
        buyoutPrice = this[AuctionItems.buyoutPrice],
        currentPrice = this[AuctionItems.currentPrice],
        category = this[AuctionItems.category],
        listingFee = this[AuctionItems.listingFee],
        createdAt = this[AuctionItems.createdAt],
        expiresAt = this[AuctionItems.expiresAt],
        quantity = this[AuctionItems.quantity],
        playerBidAmount = playerBid
    )
}
