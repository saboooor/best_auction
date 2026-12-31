package com.hacklab.best_auction.managers

import com.hacklab.best_auction.utils.AuctionSearch
import com.hacklab.best_auction.Main
import com.hacklab.best_auction.data.AuctionCategory
import com.hacklab.best_auction.data.AuctionEventData
import com.hacklab.best_auction.data.AuctionItem
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import com.hacklab.best_auction.economy.EconomyProvider
import com.hacklab.best_auction.economy.InternalEconomy
import com.hacklab.best_auction.utils.ItemUtils
import com.hacklab.best_auction.utils.formatQuote
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.*

class AuctionManager internal constructor(
    private val plugin: Main,
    private val economy: EconomyProvider,
    private val cloudEventManager: CloudEventManager,
    private val canRestore: (String) -> Boolean
) {
    constructor(plugin: Main, economy: EconomyProvider, cloudEventManager: CloudEventManager) :
        this(plugin, economy, cloudEventManager, { ItemUtils.deserializeItemStack(it) != null })

    internal fun populatedCategories(): Set<String> = transaction { activeCategories() }

    fun listItem(player: Player, startPrice: Long, buyoutPrice: Long?): Boolean {
        val slot = player.inventory.heldItemSlot
        val item = player.inventory.itemInMainHand.clone()
        
        val validation = ItemUtils.isValidForAuction(item, plugin.langManager, player)
        if (!validation.first) {
            player.sendMessage("§c${validation.second}")
            return false
        }
        
        // Check player listing limit
        val maxListings = plugin.config.getInt("auction.max_player_listings", 7)
        val currentListings = activeListingCount(player.uniqueId)
        // The count includes nonempty but unreadable items. Check visible listings only at the cap.
        if (currentListings >= maxListings && getPlayerListings(player.uniqueId).size >= maxListings) {
            player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.max_listings_reached", "$maxListings")}") 
            return false
        }
        
        // Check stack quantity limits
        val allowAnyStack = plugin.config.getBoolean("auction.allow_any_stack_quantity", true)
        if (!allowAnyStack) {
            val itemAmount = item.amount
            val maxStackSize = item.type.maxStackSize
            
            // Allow only 1 or max stack size (typically 64)
            if (itemAmount != 1 && itemAmount != maxStackSize) {
                player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.invalid_stack_quantity", "$maxStackSize")}") 
                return false
            }
        }
        
        val fee = quoteFee(player, startPrice) ?: return false
        
        val category = AuctionCategory.fromItemStack(item, plugin)
        val durationHours = plugin.config.getInt("auction.default_duration", 228)
        val createdAt = LocalDateTime.now()
        val expiresAt = createdAt.plusHours(durationHours.toLong())
        
        val listing = NewListing(
            player.uniqueId, player.name, ItemUtils.serializeItemStack(item), item.amount,
            category.name, startPrice, buyoutPrice, fee, createdAt, expiresAt
        )
        var charged = false
        val auctionId = try {
            // Serialization can succeed while losing the stack's quantity or metadata.
            if (ItemUtils.deserializeItemStack(listing.data) != item) {
                plugin.langManager.sendErrorMessage(player, "auction.item_storage_failed")
                return false
            }
            if (fee > 0 && !economy.has(player, fee.toDouble())) {
                plugin.langManager.sendErrorMessage(player, "auction.not_enough_money")
                return false
            }
            listing.save(stillHeld = { player.inventory.getItem(slot) == item }) { amount ->
                economy.withdrawPlayer(player, amount.toDouble()).also { charged = it }
            }
        } catch (e: Exception) {
            // Internal balances roll back with the listing. Vault needs compensation.
            if (charged && economy !is com.hacklab.best_auction.economy.InternalEconomy) {
                val restored = runCatching { economy.depositPlayer(player, fee.toDouble()) }.getOrDefault(false)
                if (!restored) plugin.logger.severe("Could not return listing fee $fee to ${player.uniqueId}")
            }
            plugin.logger.warning("Failed to list item: ${e.message}")
            plugin.langManager.sendErrorMessage(player, "auction.listing_failed")
            return false
        }
        if (auctionId == null) {
            plugin.langManager.sendErrorMessage(player, "auction.listing_fee_failed")
            return false
        }

        player.inventory.setItem(slot, null)
        plugin.langManager.sendSuccessMessage(player, "auction.item_listed", auctionId.toString())
        player.sendMessage("§7${plugin.langManager.getMessage(player, "auction.listing_fee", ItemUtils.formatPriceWithCurrency(fee, economy, plugin))}")
        player.sendMessage("§7${plugin.langManager.getMessage(player, "auction.expires_at", ItemUtils.formatDate(expiresAt, plugin))}")
        cloudEventManager.sendEvent(AuctionEventData.createItemListedEvent(
            serverId = plugin.config.getString("cloud.server_id", "default-server")!!,
            auctionId = auctionId,
            sellerUuid = listing.seller.toString(),
            sellerName = listing.name,
            itemName = item.itemMeta?.displayName?.ifBlank { null } ?: item.type.name,
            itemType = item.type.name,
            quantity = listing.quantity,
            startPrice = startPrice,
            buyoutPrice = buyoutPrice,
            createdAt = createdAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            expiresAt = expiresAt.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        ))
        return true
    }
    
    fun placeBid(player: Player, itemId: Int, bidAmount: Long): Boolean {
        if (!canStartBidChange(player)) return false
        var settlement: Settlement? = null
        var withdrawn = 0L
        val applyBid: Transaction.() -> Boolean = transaction@{
            repetitionAttempts = 1
            val auctionItem = AuctionItems.select {
                (AuctionItems.id eq itemId) and openAuction()
            }.singleOrNull()
            
            if (auctionItem == null) {
                player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.item_not_found")}")
                return@transaction false
            }
            
            if (auctionItem[AuctionItems.sellerUuid] == player.uniqueId.toString()) {
                player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.cannot_bid_own")}")
                return@transaction false
            }
            
            if (!canUseBidEconomy(player, auctionItem)) return@transaction false

            val currentPrice = auctionItem[AuctionItems.currentPrice]
            val buyoutPrice = auctionItem[AuctionItems.buyoutPrice]
            
            if (bidAmount <= currentPrice) {
                player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.bid_too_low_general")}")
                return@transaction false
            }
            
            // A command or an old dialog can still refer to an item missing from search.
            if (!canRestore(auctionItem[AuctionItems.itemData])) {
                plugin.langManager.sendErrorMessage(player, "auction.item_unavailable", itemId.toString())
                return@transaction false
            }
            val isBuyout = buyoutPrice != null && bidAmount >= buyoutPrice
            val displaced = if (!isBuyout && currentPrice > auctionItem[AuctionItems.startPrice] &&
                plugin.config.getBoolean("auction.notify_on_outbid", true)
            ) previousLeader(itemId, currentPrice, player.uniqueId) else null
            
            if (isBuyout) {
                val existingBidAmount = latestBidAmount(itemId, player.uniqueId.toString()) ?: 0L
                val amountToPay = (buyoutPrice!! - existingBidAmount).coerceAtLeast(0L)
                
                if (!economy.has(player, amountToPay.toDouble())) {
                    plugin.langManager.sendErrorMessage(player, "auction.bid_insufficient_funds")
                    return@transaction false
                }
                
                settlement = settleAuction(auctionItem, creditProvider, Purchase(player.uniqueId, player.name, buyoutPrice))
                if (amountToPay > 0 && !economy.withdrawPlayer(player, amountToPay.toDouble())) {
                    rollback()
                    player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.withdraw_failed")}")
                    return@transaction false
                }
                withdrawn = amountToPay
            } else {
                var error = "auction.withdraw_failed"
                val funded = replaceBid(itemId, player.uniqueId.toString(), player.name, bidAmount, creditProvider,
                    restore = { restoreBidBalance(player, itemId, it) }
                ) { difference ->
                    try {
                        if (economy.has(player, difference.toDouble())) {
                            economy.withdrawPlayer(player, difference.toDouble())
                        } else {
                            error = "auction.bid_insufficient_funds"
                            false
                        }
                    } catch (e: Exception) {
                        // The provider may have taken the money before disconnecting.
                        plugin.logger.severe("Check bid withdrawal of $difference for ${player.uniqueId} on auction $itemId: ${e.message}")
                        error = "auction.bid_payment_uncertain"
                        false
                    }
                }
                if (!funded) {
                    plugin.langManager.sendErrorMessage(player, error)
                    return@transaction false
                }

                val formattedBid = ItemUtils.formatPriceWithCurrency(bidAmount, economy, plugin)
                
                if (displaced != null) onBidOutcome {
                    try {
                        plugin.server.getPlayer(displaced)?.let { previous ->
                            plugin.langManager.sendInfoMessage(previous, "auction.outbid_live",
                                itemId.toString(), plugin.formatQuote(bidAmount))
                        }
                    } catch (e: Exception) {
                        plugin.logger.warning("Could not send outbid alert for auction $itemId: ${e.message}")
                    }
                }

                // Send cloud event for bid
                val eventData = AuctionEventData.createBidPlacedEvent(
                    serverId = plugin.config.getString("cloud.server_id", "default-server")!!,
                    auctionId = itemId,
                    bidderUuid = player.uniqueId.toString(),
                    bidderName = player.name,
                    bidAmount = bidAmount,
                    previousPrice = currentPrice
                )
                onBidOutcome {
                    try {
                        plugin.langManager.sendSuccessMessage(player, "auction.bid_placed", formattedBid)
                        cloudEventManager.sendEvent(eventData)
                    } catch (e: Exception) {
                        plugin.logger.warning("Bid $itemId committed but notification failed: ${e.message}")
                    }
                }
            }
            
            true
        }
        val success = try {
            transaction(statement = applyBid)
        } catch (e: Exception) {
            plugin.logger.warning("Could not place bid on auction $itemId: ${e.message}")
            if (withdrawn > 0 && economy !is InternalEconomy) {
                if (!runCatching { economy.depositPlayer(player, withdrawn.toDouble()) }.getOrDefault(false)) {
                    plugin.logger.severe("Failed to restore $withdrawn to ${player.uniqueId} for auction $itemId")
                }
            }
            plugin.langManager.sendErrorMessage(player, "general.unknown_error")
            return false
        }
        if (success) settlement?.let {
            deliverCredits(it.id)
            notifySettlement(it)
            plugin.langManager.sendSuccessMessage(player, "auction.buyout_success")
        }
        return success
    }
    
    fun cancelListing(player: Player, itemId: Int): Boolean {
        val result = try {
            transaction {
                val row = AuctionItems.select {
                    (AuctionItems.id eq itemId) and (AuctionItems.sellerUuid eq player.uniqueId.toString()) and openAuction()
                }.singleOrNull()
                returnListing(row, player.uniqueId, canRestore)
            }
        } catch (e: Exception) {
            plugin.logger.warning("Failed to cancel auction $itemId: ${e.message}")
            plugin.langManager.sendErrorMessage(player, "general.unknown_error")
            return false
        }
        when (result) {
            Cancellation.UNAVAILABLE -> plugin.langManager.sendErrorMessage(player, "auction.not_your_auction")
            Cancellation.HAS_BIDS -> plugin.langManager.sendErrorMessage(player, "auction.auction_has_bids")
            Cancellation.RETURNED -> {
                plugin.langManager.sendSuccessMessage(player, "auction.auction_cancelled")
                cloudEventManager.sendEvent(AuctionEventData.createAuctionCancelledEvent(
                    plugin.config.getString("cloud.server_id", "default-server")!!,
                    itemId, player.uniqueId.toString(), player.name, "cancelled_by_seller"
                ))
                return true
            }
        }
        return false
    }

    fun getActiveListings(category: AuctionCategory? = null, searchTerm: String? = null): List<AuctionItem> {
        return transaction {
            var query = AuctionItems.select { openAuction() }

            if (category != null && category != AuctionCategory.ALL) {
                val dbNames = AuctionCategory.categoryDbNames[category] ?: listOf(category.name)
                query = query.andWhere { AuctionItems.category inList dbNames }
            }

            query.orderBy(AuctionItems.createdAt to SortOrder.DESC)
                .mapNotNull { row ->
                    val item = ItemUtils.deserializeItemStack(row[AuctionItems.itemData]) ?: return@mapNotNull null
                    if (searchTerm == null || AuctionSearch.matches(item, searchTerm)) row.toAuctionItem(item = item)
                    else null
                }
        }
    }
    
    fun getPlayerListings(playerUuid: UUID): List<AuctionItem> {
        return transaction {
            AuctionItems.select {
                (AuctionItems.sellerUuid eq playerUuid.toString()) and openAuction()
            }.orderBy(AuctionItems.createdAt to SortOrder.DESC)
                .mapNotNull { it.toAuctionItem() }
        }
    }
    
    internal fun expireAuctions() {
        val now = LocalDateTime.now()
        for (id in expiredAuctionIds(now)) {
            try {
                val result = settleExpired(id, now, creditProvider, canRestore)
                if (result != null) notifySettlement(result)
            } catch (e: Exception) {
                plugin.logger.warning("Could not settle expired auction $id: ${e.message}")
            }
        }
        deliverCredits()
    }

    private val creditProvider = if (economy is InternalEconomy) "internal" else "vault:${economy.name}"

    // Exposed normally reuses the caller's transaction. A command dispatched
    // by a callback must not roll it back or announce an uncommitted refund.
    private fun canStartBidChange(player: Player): Boolean {
        if (TransactionManager.currentOrNull() == null) return true
        plugin.langManager.sendErrorMessage(player, "auction.bid_busy")
        return false
    }

    private fun canUseBidEconomy(player: Player, auction: ResultRow): Boolean {
        if (auction[AuctionItems.refundBidder] != null) {
            plugin.langManager.sendErrorMessage(player, "auction.refund_busy")
            return false
        }
        val provider = auction[AuctionItems.bidProvider] ?: return true
        if (provider == creditProvider) return true
        plugin.langManager.sendErrorMessage(player, "auction.bid_economy_unavailable")
        return false
    }

    private fun deliverCredits(auction: Int? = null) {
        payCredits(creditProvider, auction, economy is InternalEconomy, { recipient, amount ->
            economy.depositPlayer(plugin.server.getOfflinePlayer(recipient), amount.toDouble())
        }, plugin.logger::warning)
    }

    private fun notifySettlement(sale: Settlement) {
        val buyer = sale.buyer
        val seller = plugin.server.getPlayer(sale.seller)
        if (buyer == null) {
            if (seller != null) plugin.langManager.sendInfoMessage(seller, "mail.mail_expired")
            return
        }
        if (seller != null && sale.provider != creditProvider) {
            plugin.langManager.sendInfoMessage(seller, "auction.sale_payment_pending", "#${sale.id}")
        } else if (seller != null) {
            plugin.langManager.sendSuccessMessage(seller, "auction.item_sold",
                ItemUtils.formatPriceWithCurrency(buyer.price, economy, plugin))
        }
        if (!sale.buyout) plugin.server.getPlayer(buyer.uuid)?.let {
            plugin.langManager.sendSuccessMessage(it, "auction.auction_won", "#${sale.id}")
        }
        sale.refunded.forEach { uuid ->
            plugin.server.getPlayer(uuid)?.let { plugin.langManager.sendInfoMessage(it, "auction.outbid", "#${sale.id}") }
        }
        cloudEventManager.sendEvent(AuctionEventData.createItemSoldEvent(
            plugin.config.getString("cloud.server_id", "default-server")!!, sale.id,
            sale.seller.toString(), sale.sellerName, buyer.uuid.toString(), buyer.name, buyer.price, sale.buyout
        ))
    }
    
    fun cancelAuction(player: Player, auctionId: Int): Boolean = cancelListing(player, auctionId)

    fun getPlayerBids(playerUuid: UUID): List<AuctionItem> = getPlayerBids(playerUuid, null)

    // My Bids can still offer cancellation when the listing itself cannot be displayed.
    internal fun getPlayerBids(playerUuid: UUID, missingItem: ItemStack?): List<AuctionItem> = transaction {
        playerBidRows(playerUuid).mapNotNull { row ->
            val item = ItemUtils.deserializeItemStack(row[AuctionItems.itemData]) ?: missingItem
            row.toAuctionItem(row[Bids.bidAmount], item)
        }
    }
    
    fun cancelPlayerBid(player: Player, auctionId: Int): Boolean {
        if (!canStartBidChange(player)) return false
        val bidder = player.uniqueId.toString()
        val external = economy !is InternalEconomy
        val bidAmount = try {
            transaction {
                // Check if the auction exists and is still active
                val auctionItem = AuctionItems.select { 
                    (AuctionItems.id eq auctionId) and openAuction()
                }.singleOrNull()
                
                if (auctionItem == null) {
                    player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.item_not_found")}")
                    return@transaction null
                }
                
                if (!canUseBidEconomy(player, auctionItem)) return@transaction null

                val amount = if (external) {
                    reserveRefund(auctionItem, bidder, creditProvider)
                } else {
                    refundBid(auctionItem, bidder) { economy.depositPlayer(player, it.toDouble()) }
                }
                if (amount == null) plugin.langManager.sendErrorMessage(player, "auction.no_bid_found")
                amount
            }
        } catch (e: Exception) {
            plugin.logger.warning("Failed to cancel player bid: ${e.message}")
            plugin.langManager.sendErrorMessage(player, "general.unknown_error")
            return false
        } ?: return false

        val outcome = if (external) payReservedRefund(player, auctionId, bidAmount) ?: return false
            else RefundOutcome.PAID

        when (outcome) {
            RefundOutcome.REJECTED -> {
                plugin.langManager.sendErrorMessage(player, "auction.refund_rejected")
                return false
            }
            RefundOutcome.UNKNOWN -> plugin.langManager.sendErrorMessage(player, "auction.refund_uncertain")
            RefundOutcome.PAID -> plugin.langManager.sendSuccessMessage(player, "auction.bid_cancelled_success",
                ItemUtils.formatPriceWithCurrency(bidAmount, economy, plugin))
        }
        cloudEventManager.sendEvent(AuctionEventData.createBidCancelledEvent(
            serverId = plugin.config.getString("cloud.server_id", "default-server")!!,
            auctionId = auctionId,
            bidderUuid = bidder,
            bidderName = player.name,
            refundAmount = bidAmount
        ))
        return true
    }

    private fun payReservedRefund(player: Player, auctionId: Int, amount: Long): RefundOutcome? {
        val bidder = player.uniqueId.toString()
        val result = try {
            if (economy.depositPlayer(player, amount.toDouble())) RefundOutcome.PAID else RefundOutcome.REJECTED
        } catch (e: Exception) {
            plugin.logger.warning("Check refund of $amount to $bidder for auction $auctionId: ${e.message}")
            RefundOutcome.UNKNOWN
        }
        try {
            transaction { finishRefund(auctionId, bidder, result) }
        } catch (e: Exception) {
            plugin.logger.severe("Could not record $result refund for auction $auctionId. Check on restart: ${e.message}")
            plugin.langManager.sendErrorMessage(player, "auction.refund_uncertain")
            return null
        }
        return result
    }

    private fun restoreBidBalance(player: Player, id: Int, delta: Long) {
        // Internal balances are already part of the rolled-back SQLite transaction.
        if (economy is InternalEconomy) return
        val restored = try {
            economy.depositPlayer(player, delta.toDouble())
        } catch (_: Exception) {
            false
        }
        if (!restored) plugin.logger.severe(
            "Check balance adjustment of $delta for ${player.uniqueId} after auction $id rolled back"
        )
    }

    fun getAuctionInfo(auctionId: Int, playerUuid: UUID? = null): AuctionItem? {
        return transaction {
            try {
                val auctionRow = AuctionItems.select { 
                    (AuctionItems.id eq auctionId) and openAuction()
                }.singleOrNull()
                
                if (auctionRow == null) return@transaction null
                val bid = playerUuid?.let { latestBidAmount(auctionId, it.toString()) }
                auctionRow.toAuctionItem(bid)
            } catch (e: Exception) {
                plugin.logger.warning("Failed to get auction info for ID $auctionId: ${e.message}")
                null
            }
        }
    }

    internal fun quoteFee(player: Player, price: Long): Long? {
        val stack = player.inventory.itemInMainHand
        if (stack.type.isAir) {
            plugin.langManager.sendErrorMessage(player, "auction.no_item_in_hand")
            return null
        }
        val fee = listingFee(plugin.config, price, stack.amount == stack.maxStackSize)
        if (fee == null) {
            plugin.logger.warning("Check auction.listing_fee_mode, listing_fee_rate and fee limits in config.yml")
            plugin.langManager.sendErrorMessage(player, "auction.fee_unavailable")
        }
        return fee
    }

    // Test data generation method
    fun createAuctionItem(
        sellerUuid: UUID,
        sellerName: String,
        itemStack: ItemStack,
        startingPrice: Long,
        currentPrice: Long,
        buyoutPrice: Long?,
        category: String
    ): Int? {
        val expiresAt = LocalDateTime.now().plusDays(7).plusHours(kotlin.random.Random.nextLong(1, 24))
        
        return transaction {
            try {
                val auctionId = AuctionItems.insert {
                    it[AuctionItems.sellerUuid] = sellerUuid.toString()
                    it[AuctionItems.sellerName] = sellerName
                    it[AuctionItems.itemData] = ItemUtils.serializeItemStack(itemStack)
                    it[AuctionItems.startPrice] = startingPrice
                    it[AuctionItems.buyoutPrice] = buyoutPrice
                    it[AuctionItems.currentPrice] = currentPrice
                    it[AuctionItems.category] = category
                    it[AuctionItems.listingFee] = 0L // No fee for test data
                    it[AuctionItems.expiresAt] = expiresAt
                    it[AuctionItems.quantity] = itemStack.amount
                } get AuctionItems.id
                
                auctionId.value
            } catch (e: Exception) {
                plugin.logger.warning("Failed to create test auction item: ${e.message}")
                null
            }
        }
    }
}
