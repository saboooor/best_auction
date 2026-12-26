package com.hacklab.best_auction.commands

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.utils.ItemUtils
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.plugin.IllegalPluginAccessException
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.util.UUID

private const val PAGE_SIZE = 8

internal data class PastListing(
    val id: Int, val data: String, val quantity: Int, val listedAt: LocalDateTime, val sold: Boolean
)

internal data class HistoryPage(val page: Int, val pages: Int, val entries: List<PastListing>)

internal fun sellerHistory(seller: UUID, requested: Int): HistoryPage = transaction {
    val query = AuctionItems.slice(
        AuctionItems.id, AuctionItems.itemData, AuctionItems.quantity, AuctionItems.createdAt, AuctionItems.isSold
    ).select { (AuctionItems.sellerUuid eq seller.toString()) and (AuctionItems.isActive eq false) }
    val pages = ((query.count() + PAGE_SIZE - 1) / PAGE_SIZE).toInt().coerceAtLeast(1)
    val page = requested.coerceIn(1, pages)
    val entries = query.orderBy(AuctionItems.createdAt to SortOrder.DESC, AuctionItems.id to SortOrder.DESC)
        .limit(PAGE_SIZE, (page - 1L) * PAGE_SIZE).map {
            PastListing(it[AuctionItems.id].value, it[AuctionItems.itemData], it[AuctionItems.quantity],
                it[AuctionItems.createdAt], it[AuctionItems.isSold])
        }
    HistoryPage(page, pages, entries)
}

internal fun showAuctionHistory(plugin: Main, player: Player, requested: Int) {
    val scheduler = plugin.server.scheduler
    val seller = player.uniqueId
    scheduler.runTaskAsynchronously(plugin, Runnable {
        val result = try {
            sellerHistory(seller, requested)
        } catch (e: Exception) {
            plugin.logger.warning("Could not load auction history for $seller: ${e.message}")
            null
        }
        val display = Runnable display@{
            if (!player.isOnline) return@display
            val lang = plugin.langManager
            if (result == null) {
                lang.sendErrorMessage(player, "history.failed")
            } else if (result.entries.isEmpty()) {
                lang.sendInfoMessage(player, "history.empty")
            } else {
                lang.sendInfoMessage(player, "history.header", result.page.toString(), result.pages.toString())
                for (entry in result.entries) {
                    val item = ItemUtils.deserializeItemStack(entry.data)
                    val name = item?.itemMeta?.displayName()?.let {
                        PlainTextComponentSerializer.plainText().serialize(it).takeIf(String::isNotBlank)
                    } ?: item?.type?.name?.replace('_', ' ') ?: lang.getMessage(player, "history.unknown")
                    val status = lang.getMessage(player, if (entry.sold) "history.sold" else "history.unsold")
                    lang.sendMessage(player, "history.entry", entry.id.toString(), entry.quantity.toString(),
                        name, ItemUtils.formatDate(entry.listedAt, plugin), status)
                }
                if (result.page < result.pages) {
                    lang.sendInfoMessage(player, "history.next", (result.page + 1).toString())
                }
            }
        }
        try {
            scheduler.runTask(plugin, display)
        } catch (e: IllegalPluginAccessException) {
            // Shutdown can disable the plugin while the database query is in flight.
            if (plugin.isEnabled) throw e
        }
    })
}
