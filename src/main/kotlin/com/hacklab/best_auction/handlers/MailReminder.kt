package com.hacklab.best_auction.handlers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.MailBox
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.IllegalPluginAccessException
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.UUID

internal fun pendingMailCount(owner: UUID): Long = transaction {
    MailBox.slice(MailBox.id).select {
        (MailBox.playerUuid eq owner.toString()) and (MailBox.isCollected eq false)
    }.count()
}

internal class MailReminder(private val plugin: Main) : Listener {
    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        if (!plugin.config.getBoolean("mail.notify_on_join", true)) return
        val player = event.player
        val command = plugin.getCommand("auction") ?: return
        if (!command.testPermissionSilent(player)) return

        val owner = player.uniqueId
        val scheduler = plugin.server.scheduler
        scheduler.runTaskLaterAsynchronously(plugin, Runnable count@{
            val count = try {
                pendingMailCount(owner)
            } catch (e: Exception) {
                plugin.logger.warning("Could not check mail for $owner: ${e.message}")
                return@count
            }
            if (count == 0L || !plugin.isEnabled) return@count
            val reminder = Runnable remind@{
                if (!player.isOnline || !command.testPermissionSilent(player)) return@remind
                val message = plugin.langManager.getMessage(player, "mail.join_reminder", count.toString())
                player.sendMessage(Component.text(message, NamedTextColor.YELLOW)
                    .clickEvent(ClickEvent.runCommand("/ah mail")))
            }
            try {
                scheduler.runTask(plugin, reminder)
            } catch (e: IllegalPluginAccessException) {
                // Shutdown can race the enabled check after the mail query.
                if (plugin.isEnabled) throw e
            }
        }, 20L)
    }
}
