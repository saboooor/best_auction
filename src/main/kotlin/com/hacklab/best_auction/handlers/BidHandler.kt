package com.hacklab.best_auction.handlers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.commands.checkAuctionAccess
import com.hacklab.best_auction.utils.ItemUtils
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.AsyncPlayerChatEvent
import org.bukkit.event.player.PlayerQuitEvent
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class BidHandler(private val plugin: Main) : Listener {
    
    private val activeBids = ConcurrentHashMap<UUID, BidSession>()
    private val confirmations = Confirmations()

    data class BidSession(val itemId: Int, val currentPrice: Long)
    sealed interface Action
    data class BuyoutSession(val itemId: Int, val buyoutPrice: Long) : Action
    data class CancellationSession(val auctionId: Int) : Action

    internal class Confirmations(private val now: () -> Long = System::nanoTime) {
        private data class Pending(val action: Action, val started: Long)

        private val pending = ConcurrentHashMap<UUID, Pending>()
        private val lifetime = Duration.ofMinutes(5).toNanos()

        fun start(player: UUID, action: Action) {
            pending[player] = Pending(action, now())
        }

        fun take(player: UUID): Action? {
            val session = pending.remove(player) ?: return null
            return session.action.takeIf { now() - session.started < lifetime }
        }

        fun clear(player: UUID) {
            pending.remove(player)
        }
    }

    fun startBid(player: Player, itemId: Int, currentPrice: Long) {
        confirmations.clear(player.uniqueId)
        activeBids[player.uniqueId] = BidSession(itemId, currentPrice)
    }

    fun startBuyout(player: Player, itemId: Int, buyoutPrice: Long) {
        activeBids.remove(player.uniqueId)
        confirmations.start(player.uniqueId, BuyoutSession(itemId, buyoutPrice))
    }

    fun startCancellation(player: Player, auctionId: Int) {
        activeBids.remove(player.uniqueId)
        confirmations.start(player.uniqueId, CancellationSession(auctionId))
    }

    internal fun clearPending(player: Player) {
        confirmations.clear(player.uniqueId)
        activeBids.remove(player.uniqueId)
    }

    @EventHandler
    fun onPlayerQuit(event: PlayerQuitEvent) = clearPending(event.player)

    fun handleConfirmCommand(sender: CommandSender) {
        if (sender !is Player) {
            sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
            return
        }
        when (val action = confirmations.take(sender.uniqueId)) {
            is CancellationSession -> plugin.auctionManager.cancelAuction(sender, action.auctionId)
            is BuyoutSession -> plugin.auctionManager.placeBid(sender, action.itemId, action.buyoutPrice)
            null -> plugin.langManager.sendErrorMessage(sender, "general.no_pending_confirmation")
        }
    }

    @EventHandler
    fun onPlayerChat(event: AsyncPlayerChatEvent) {
        val player = event.player
        val message = event.message.trim()
        
        if (activeBids.containsKey(player.uniqueId)) {
            event.isCancelled = true
            handleBidInput(player, message)
        }
        // Buyout and cancellation handling was removed because it moved to commands
    }
    
    private fun handleBidInput(player: Player, input: String) {
        val session = activeBids.remove(player.uniqueId) ?: return
        
        // Preserve the legacy Japanese cancellation alias.
        if (input.equals("cancel", ignoreCase = true) || input.equals("\u30ad\u30e3\u30f3\u30bb\u30eb", ignoreCase = true)) {
            player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.bid_cancelled")}")
            return
        }
        
        // Parse bid amount - allow both direct numbers and formatted text
        val bidAmount = ItemUtils.parseAmount(input)
        if (bidAmount == null) {
            player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.invalid_bid_format")}")
            player.sendMessage("§7${plugin.langManager.getMessage(player, "auction.bid_format_example")}: 1000, 1k, 1.5k, 1m, 2.5b")
            return
        }
        
        if (bidAmount <= session.currentPrice) {
            player.sendMessage("§c${plugin.langManager.getMessage(player, "auction.bid_too_low", "${ItemUtils.formatPrice(session.currentPrice + 1)}")}")
            return
        }
        
        // Confirmation message
        player.sendMessage("§a${plugin.langManager.getMessage(player, "auction.bid_processing")}")
        player.sendMessage("§7${plugin.langManager.getMessage(player, "auction.bid_amount")}: §e${ItemUtils.formatPrice(bidAmount)} gil")
        
        plugin.server.scheduler.runTask(plugin, Runnable {
            if (player.isOnline && plugin.checkAuctionAccess(player)) {
                plugin.auctionManager.placeBid(player, session.itemId, bidAmount)
            }
        })
    }
    
    
    
}