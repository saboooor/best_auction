package com.hacklab.best_auction.managers

import com.hacklab.best_auction.data.AuctionSyncData
import com.hacklab.best_auction.data.BidSyncData
import com.hacklab.best_auction.database.AuctionItems
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.Damageable
import org.jetbrains.exposed.sql.ResultRow
import java.time.format.DateTimeFormatter

internal fun syncItem(row: ResultRow, bids: List<BidSyncData>, restore: (String) -> ItemStack?): AuctionSyncData {
    val id = row[AuctionItems.id].value
    val data = row[AuctionItems.itemData]
    val item = checkNotNull(row.restoreListingItem(restore)) { "Cannot restore item for auction $id" }
    val meta = item.itemMeta
    return AuctionSyncData(
        auctionId = id,
        sellerUuid = row[AuctionItems.sellerUuid],
        sellerName = row[AuctionItems.sellerName],
        itemName = meta?.displayName?.takeIf { it.isNotBlank() } ?: item.type.name,
        itemType = item.type.name,
        quantity = row[AuctionItems.quantity],
        startPrice = row[AuctionItems.startPrice],
        buyoutPrice = row[AuctionItems.buyoutPrice],
        currentPrice = row[AuctionItems.currentPrice],
        category = row[AuctionItems.category],
        listingFee = row[AuctionItems.listingFee],
        createdAt = row[AuctionItems.createdAt].format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
        expiresAt = row[AuctionItems.expiresAt].format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
        isActive = row[AuctionItems.isActive],
        isSold = row[AuctionItems.isSold],
        bids = bids,
        itemLore = meta?.lore,
        itemEnchantments = meta?.enchants?.mapKeys { it.key.key.toString() },
        itemData = data,
        itemDurability = (meta as? Damageable)?.takeIf { it.hasDamageValue() }?.damage,
        itemCustomModelData = meta?.takeIf { it.hasCustomModelData() }?.customModelData
    )
}
