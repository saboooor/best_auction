package com.hacklab.best_auction.managers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.data.MailItem
import com.hacklab.best_auction.database.MailBox
import com.hacklab.best_auction.utils.ItemUtils
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.*

class MailManager(private val plugin: Main) {

    fun sendMail(playerUuid: UUID, playerName: String, item: ItemStack, reason: String) {
        val data = ItemUtils.serializeItemStack(item)
        check(data.isNotEmpty()) { "Could not serialize mail for $playerUuid" }
        transaction {
            MailBox.insert {
                it[MailBox.playerUuid] = playerUuid.toString()
                it[MailBox.playerName] = playerName
                it[itemData] = data
                it[MailBox.reason] = reason
            }
        }
    }

    fun getPlayerMail(player: Player): List<MailItem> {
        return transaction {
            MailBox.select { 
                (MailBox.playerUuid eq player.uniqueId.toString()) and 
                not(MailBox.isCollected) 
            }.map { row ->
                val item = ItemUtils.deserializeItemStack(row[MailBox.itemData])
                if (item != null) {
                    MailItem(
                        id = row[MailBox.id].value,
                        playerUuid = UUID.fromString(row[MailBox.playerUuid]),
                        playerName = row[MailBox.playerName],
                        itemStack = item,
                        reason = row[MailBox.reason],
                        createdAt = row[MailBox.createdAt]
                    )
                } else {
                    null
                }
            }.filterNotNull()
        }
    }

    fun collectMail(player: Player, mailId: Int): Boolean {
        val result = try {
            claimMail(player.inventory, player.uniqueId, mailId, ItemUtils::deserializeItemStack)
        } catch (e: Exception) {
            plugin.logger.warning("Failed to collect mail $mailId for ${player.uniqueId}: ${e.message}")
            plugin.langManager.sendErrorMessage(player, "general.unknown_error")
            return false
        }
        when (result) {
            Claim.COLLECTED -> plugin.langManager.sendSuccessMessage(player, "mail.mail_collected")
            Claim.UNAVAILABLE -> plugin.langManager.sendErrorMessage(player, "mail.mail_not_found")
            Claim.UNREADABLE -> plugin.langManager.sendErrorMessage(player, "mail.restore_failed")
            Claim.FULL -> plugin.langManager.sendErrorMessage(player, "mail.inventory_full")
        }
        return result == Claim.COLLECTED
    }

    fun openMailBox(player: Player) {
        com.hacklab.best_auction.ui.MailDialog.open(player, plugin)
    }

    fun handleMailBoxClick(player: Player, clickedItem: ItemStack): Boolean {
        if (clickedItem.type == Material.ARROW) {
            // Back to main auction GUI
            return true // Let caller handle this
        }
        
        if (clickedItem.type == Material.PAPER) {
            // Empty mailbox indicator - do nothing
            return false
        }
        
        val meta = clickedItem.itemMeta ?: return false
        val lore = meta.lore ?: return false
        
        // Extract mail ID from lore
        val idLine = lore.find { it.startsWith("§8ID: ") }
        val mailId = idLine?.replace("§8ID: ", "")?.toIntOrNull() ?: return false
        
        // Collect the mail
        if (collectMail(player, mailId)) {
            // Refresh mailbox after successful collection
            plugin.server.scheduler.runTaskLater(plugin, Runnable {
                openMailBox(player)
            }, 1L)
        }
        
        return false
    }
}

internal enum class Claim { COLLECTED, UNAVAILABLE, UNREADABLE, FULL }

internal fun claimMail(
    inventory: PlayerInventory, owner: UUID, mailId: Int, restore: (String) -> ItemStack?
): Claim {
    var before: Array<ItemStack?>? = null
    var committed = false
    try {
        val result = transaction {
            repetitionAttempts = 1 // Never replay an inventory mutation.
            val claimed = MailBox.update({
                (MailBox.id eq mailId) and (MailBox.playerUuid eq owner.toString()) and not(MailBox.isCollected)
            }) { it[isCollected] = true }
            if (claimed != 1) return@transaction Claim.UNAVAILABLE

            val data = MailBox.select { MailBox.id eq mailId }.single()[MailBox.itemData]
            val item = restore(data)
            if (item == null) {
                rollback()
                return@transaction Claim.UNREADABLE
            }

            // addItem may mutate its argument and existing stacks, even with leftovers.
            before = inventory.storageContents.map { it?.clone() }.toTypedArray()
            if (inventory.addItem(item).isNotEmpty()) {
                rollback()
                return@transaction Claim.FULL
            }
            Claim.COLLECTED
        }
        committed = result == Claim.COLLECTED
        return result
    } finally {
        if (!committed) before?.let { inventory.storageContents = it }
    }
}
