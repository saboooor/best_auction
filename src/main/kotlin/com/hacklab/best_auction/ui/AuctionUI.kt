package com.hacklab.best_auction.ui

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.data.AuctionCategory
import com.hacklab.best_auction.data.AuctionItem
import com.hacklab.best_auction.utils.ItemUtils
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.InventoryHolder
import org.bukkit.event.inventory.InventoryDragEvent
import java.util.UUID

class AuctionUI : Listener {

    companion object {
        private const val ITEMS_PER_PAGE = 36

        data class PaginationSession(
            val type: SessionType,
            val category: AuctionCategory = AuctionCategory.ALL,
            val searchTerm: String? = null
        )

        enum class SessionType {
            MAIN, SEARCH, MY_LISTINGS, MY_BIDS
        }

        fun openMainUI(player: Player, plugin: Main) {
            AuctionMenu.open(player, plugin)
        }

        fun openCategoryUI(player: Player, plugin: Main, category: AuctionCategory, page: Int = 0) {
            showPage(player, plugin, PaginationSession(SessionType.MAIN, category), page)
        }

        fun openSearchUI(player: Player, plugin: Main, searchTerm: String, page: Int = 0) {
            showPage(player, plugin, PaginationSession(SessionType.SEARCH, searchTerm = searchTerm), page)
        }

        private fun showPage(player: Player, plugin: Main, session: PaginationSession, page: Int) {
            val auctions = plugin.auctionManager
            fun label(key: String) = plugin.langManager.getMessage(player, key)
            val (title, items) = when (session.type) {
                SessionType.MAIN -> getCategoryDisplayName(session.category, plugin, player) to
                    auctions.getActiveListings(session.category)
                SessionType.SEARCH -> "${label("ui.search_results")}: ${session.searchTerm}" to
                    auctions.getActiveListings(searchTerm = session.searchTerm)
                SessionType.MY_LISTINGS -> label("ui.your_auctions") to auctions.getPlayerListings(player.uniqueId)
                SessionType.MY_BIDS -> label("ui.my_bids") to auctions.getPlayerBids(player.uniqueId)
            }
            val window = PageWindow(items.size, page)
            val visible = items.subList(window.start, window.end)
            val holder = AuctionInventory(player.uniqueId, session, window.page, visible.map { it.id })
            val inventory = Bukkit.createInventory(holder, 54, "§6$title")
            holder.contents = inventory
            visible.forEachIndexed { slot, item ->
                val display = if (session.type == SessionType.MY_BIDS) createBidDisplayItem(item, player, plugin)
                    else createAuctionDisplayItem(item, player, plugin)
                inventory.setItem(slot, display)
            }
            addSubPageNavigationButtons(inventory, plugin, player, window.page, items.size)
            player.openInventory(inventory)
        }

        fun getCategoryDisplayName(category: AuctionCategory, plugin: Main, player: Player): String {
            return when (category) {
                AuctionCategory.ALL -> plugin.langManager.getMessage(player, "category.all")
                AuctionCategory.BLOCKS -> plugin.langManager.getMessage(player, "category.blocks")
                AuctionCategory.FOOD -> plugin.langManager.getMessage(player, "category.food")
                AuctionCategory.WEAPONS_EQUIPMENT -> plugin.langManager.getMessage(player, "category.weapons_equipment")
                AuctionCategory.ENCHANTMENTS -> plugin.langManager.getMessage(player, "category.enchantments")
                AuctionCategory.OTHERS -> plugin.langManager.getMessage(player, "category.others")
            }
        }
        
        private fun createAuctionDisplayItem(auctionItem: AuctionItem, player: Player, plugin: Main): ItemStack {
            val displayItem = auctionItem.itemStack.clone()
            val originalMeta = auctionItem.itemStack.itemMeta!!
            val meta = displayItem.itemMeta!!
            
            // Official item name (generated from the Material name)
            val officialName = displayItem.type.name.replace("_", " ").lowercase()
                .split(" ").joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
            
            // Display name (use the original custom name if present, otherwise the official name)
            val displayName = if (originalMeta.hasDisplayName()) {
                originalMeta.displayName!!
            } else {
                officialName
            }
            
            meta.setDisplayName("§6$displayName")
            
            val lore = mutableListOf<String>()
            lore.add("§7Item name: §f$officialName")
            if (originalMeta.hasDisplayName()) {
                lore.add("§7Custom name: §f${originalMeta.displayName}")
            }
            lore.add("§7${plugin.langManager.getMessage(player, "ui.seller")}: §f${auctionItem.sellerName}")
            lore.add("§7${plugin.langManager.getMessage(player, "ui.current_bid")}: §a${ItemUtils.formatPriceWithCurrency(auctionItem.currentPrice, plugin.getEconomyProvider(), plugin)}")
            
            if (auctionItem.buyoutPrice != null) {
                lore.add("§7${plugin.langManager.getMessage(player, "ui.buyout_price")}: §e${ItemUtils.formatPriceWithCurrency(auctionItem.buyoutPrice, plugin.getEconomyProvider(), plugin)}")
            }
            
            lore.add("§7Quantity: §f${auctionItem.quantity}")
            lore.add("§7Expires: §f${ItemUtils.formatDate(auctionItem.expiresAt, plugin)}")
            val timeRemaining = ItemUtils.formatTimeRemaining(auctionItem.expiresAt, plugin.langManager, player)
            lore.add("§7${plugin.langManager.getMessage(player, "time.remaining", timeRemaining)}")
            lore.add("")
            // Check if this is the player's own item
            if (auctionItem.sellerUuid == player.uniqueId) {
                lore.add("§c${plugin.langManager.getMessage(player, "ui.click_to_cancel")}")
                lore.add("§7${plugin.langManager.getMessage(player, "ui.cancel_warning")}")
            } else {
                lore.add("§e${plugin.langManager.getMessage(player, "ui.click_to_bid")}")
                if (auctionItem.buyoutPrice != null) {
                    lore.add("§e${plugin.langManager.getMessage(player, "ui.click_to_buyout")}")
                }
            }
            lore.add("")
            lore.add("§8ID: ${auctionItem.id}")
            
            meta.lore = lore
            displayItem.itemMeta = meta
            
            return displayItem
        }
        
        fun openMyBidsUI(player: Player, plugin: Main, page: Int = 0) {
            showPage(player, plugin, PaginationSession(SessionType.MY_BIDS), page)
        }

        private fun createBidDisplayItem(auctionItem: AuctionItem, player: Player, plugin: Main): ItemStack {
            val displayItem = auctionItem.itemStack.clone()
            val originalMeta = auctionItem.itemStack.itemMeta!!
            val meta = displayItem.itemMeta!!
            
            // Official item name (generated from the Material name)
            val officialName = displayItem.type.name.replace("_", " ").lowercase()
                .split(" ").joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
            
            // Display name (use the original custom name if present, otherwise the official name)
            val displayName = if (originalMeta.hasDisplayName()) {
                originalMeta.displayName!!
            } else {
                officialName
            }
            
            meta.setDisplayName("§6$displayName")
            
            val lore = mutableListOf<String>()
            lore.add("§7Item name: §f$officialName")
            if (originalMeta.hasDisplayName()) {
                lore.add("§7Custom name: §f${originalMeta.displayName}")
            }
            lore.add("§7${plugin.langManager.getMessage(player, "ui.seller")}: §f${auctionItem.sellerName}")
            lore.add("§7${plugin.langManager.getMessage(player, "ui.current_bid")}: §a${ItemUtils.formatPriceWithCurrency(auctionItem.currentPrice, plugin.getEconomyProvider(), plugin)}")
            
            // Show player's bid amount
            if (auctionItem.playerBidAmount != null) {
                lore.add("§7${plugin.langManager.getMessage(player, "ui.your_bid")}: §e${ItemUtils.formatPriceWithCurrency(auctionItem.playerBidAmount, plugin.getEconomyProvider(), plugin)}")
                
                // Show if player is winning or losing
                if (auctionItem.playerBidAmount == auctionItem.currentPrice) {
                    lore.add("§a${plugin.langManager.getMessage(player, "ui.winning_bid")}")
                } else {
                    lore.add("§c${plugin.langManager.getMessage(player, "ui.outbid")}")
                }
            }
            
            if (auctionItem.buyoutPrice != null) {
                lore.add("§7${plugin.langManager.getMessage(player, "ui.buyout_price")}: §e${ItemUtils.formatPriceWithCurrency(auctionItem.buyoutPrice, plugin.getEconomyProvider(), plugin)}")
            }
            
            lore.add("§7Quantity: §f${auctionItem.quantity}")
            lore.add("§7Expires: §f${ItemUtils.formatDate(auctionItem.expiresAt, plugin)}")
            val timeRemaining = ItemUtils.formatTimeRemaining(auctionItem.expiresAt, plugin.langManager, player)
            lore.add("§7${plugin.langManager.getMessage(player, "time.remaining", timeRemaining)}")
            lore.add("")
            lore.add("§e${plugin.langManager.getMessage(player, "ui.click_to_change_bid")}")
            lore.add("§c${plugin.langManager.getMessage(player, "ui.right_click_to_cancel_bid")}")
            lore.add("§7${plugin.langManager.getMessage(player, "ui.cancel_bid_warning")}")
            lore.add("")
            lore.add("§8ID: ${auctionItem.id}")
            
            meta.lore = lore
            displayItem.itemMeta = meta
            
            return displayItem
        }

        private fun addSubPageNavigationButtons(inventory: Inventory, plugin: Main, player: Player, currentPage: Int, totalItems: Int) {
            val totalPages = maxOf((totalItems + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE, 1)

            // Previous page (slot 48)
            if (currentPage > 0) {
                val prevItem = ItemStack(Material.SPECTRAL_ARROW)
                val prevMeta = prevItem.itemMeta!!
                prevMeta.setDisplayName("§e« §a" + plugin.langManager.getMessage(player, "ui.previous_page"))
                prevMeta.lore = listOf(
                    "§7" + plugin.langManager.getMessage(player, "ui.page_info", "${currentPage + 1}", "$totalPages")
                )
                prevItem.itemMeta = prevMeta
                inventory.setItem(48, prevItem)
            }

            // Page info (slot 49)
            val pageInfoItem = ItemStack(Material.BOOK)
            val pageInfoMeta = pageInfoItem.itemMeta!!
            pageInfoMeta.setDisplayName("§e" + plugin.langManager.getMessage(player, "ui.page_indicator"))
            pageInfoMeta.lore = listOf(
                "§7" + plugin.langManager.getMessage(player, "ui.current_page", "${currentPage + 1}"),
                "§7" + plugin.langManager.getMessage(player, "ui.total_pages", "$totalPages"),
                "§7" + plugin.langManager.getMessage(player, "ui.total_items", "$totalItems")
            )
            pageInfoItem.itemMeta = pageInfoMeta
            inventory.setItem(49, pageInfoItem)

            // Next page (slot 50)
            if (currentPage < totalPages - 1) {
                val nextItem = ItemStack(Material.TIPPED_ARROW)
                val nextMeta = nextItem.itemMeta!!
                nextMeta.setDisplayName("§a" + plugin.langManager.getMessage(player, "ui.next_page") + " §e»")
                nextMeta.lore = listOf(
                    "§7" + plugin.langManager.getMessage(player, "ui.page_info", "${currentPage + 1}", "$totalPages")
                )
                nextItem.itemMeta = nextMeta
                inventory.setItem(50, nextItem)
            }

            // Back button (slot 53)
            val backItem = ItemStack(Material.ARROW)
            val backMeta = backItem.itemMeta!!
            backMeta.setDisplayName("§c" + plugin.langManager.getMessage(player, "ui.back"))
            backItem.itemMeta = backMeta
            inventory.setItem(53, backItem)
        }
    }

    internal class PageWindow(size: Int, requested: Int) {
        val page = requested.coerceIn(0, (size - 1).coerceAtLeast(0) / ITEMS_PER_PAGE)
        val start = page * ITEMS_PER_PAGE
        val end = start + minOf(ITEMS_PER_PAGE, size - start)
    }

    internal class AuctionInventory(
        val owner: UUID, val session: PaginationSession, val page: Int, val auctionIds: List<Int>
    ) : InventoryHolder {
        lateinit var contents: Inventory
        override fun getInventory(): Inventory = contents

        fun canUse(player: Player, plugin: Main): Boolean {
            if (!player.isOnline || player.openInventory.topInventory.holder !== this) return false
            if (plugin.getCommand("auction")?.testPermissionSilent(player) == true) return true
            player.closeInventory()
            plugin.langManager.sendErrorMessage(player, "command.no_permission")
            return false
        }
    }

    fun openMyListingsUI(player: Player, plugin: Main, page: Int = 0) {
        showPage(player, plugin, PaginationSession(SessionType.MY_LISTINGS), page)
    }

    @EventHandler
    fun onInventoryDrag(event: InventoryDragEvent) {
        val top = event.view.topInventory
        if (top.holder is AuctionInventory && event.rawSlots.any { it in 0 until top.size }) {
            event.isCancelled = true
        }
    }

    @EventHandler(ignoreCancelled = true)
    fun onInventoryClick(event: InventoryClickEvent) {
        val holder = event.view.topInventory.holder as? AuctionInventory ?: return
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        val slot = event.rawSlot
        if (player.uniqueId != holder.owner || slot !in 0 until event.view.topInventory.size || event.currentItem == null) return
        if (!event.isLeftClick && !event.isRightClick) return
        val plugin = Main.instance
        val rightClick = event.isRightClick

        // Inventory transitions must happen after the click event. Ignore stale clicks.
        plugin.server.scheduler.runTask(plugin, Runnable {
            if (!holder.canUse(player, plugin)) return@Runnable
            when (slot) {
                48 -> showPage(player, plugin, holder.session, holder.page - 1)
                50 -> showPage(player, plugin, holder.session, holder.page + 1)
                53 -> openMainUI(player, plugin)
                else -> holder.auctionIds.getOrNull(slot)?.let { id ->
                    player.closeInventory()
                    selectAuction(player, plugin, holder, id, rightClick)
                }
            }
        })
    }

    private fun selectAuction(player: Player, plugin: Main, holder: AuctionInventory, id: Int, rightClick: Boolean) {
        val changing = holder.session.type == SessionType.MY_BIDS
        if (changing && rightClick) {
            plugin.auctionManager.cancelPlayerBid(player, id)
            openMyBidsUI(player, plugin, holder.page)
            return
        }

        val auction = plugin.auctionManager.getAuctionInfo(id, if (changing) player.uniqueId else null)
        when {
            auction == null -> plugin.langManager.sendErrorMessage(player, "auction.item_not_found")
            changing -> BidDialog.open(player, plugin, auction, changing = true)
            auction.sellerUuid == player.uniqueId -> {
                plugin.langManager.sendErrorMessage(player, "ui.confirm_cancel")
                player.sendMessage("§7${plugin.langManager.getMessage(player, "ui.type_confirm_cancel")}")
                plugin.bidHandler.startCancellation(player, id)
            }
            rightClick && auction.buyoutPrice != null -> {
                val price = ItemUtils.formatPriceWithCurrency(auction.buyoutPrice, plugin.getEconomyProvider(), plugin)
                plugin.langManager.sendInfoMessage(player, "ui.confirm_buyout", price)
                plugin.bidHandler.startBuyout(player, id, auction.buyoutPrice)
            }
            else -> BidDialog.open(player, plugin, auction)
        }
    }
}
