package com.hacklab.best_auction.commands

import com.hacklab.best_auction.Main
import org.bukkit.entity.Player
import org.bukkit.command.Command
import org.bukkit.configuration.ConfigurationSection

internal fun Command.configureAuctionAccess(config: ConfigurationSection) {
    if (!config.getBoolean("permissions.require_permission", false)) return

    val node = config.getString("permissions.base_permission")?.trim()
        ?.takeIf { it.isNotEmpty() && ';' !in it && it.none(Char::isWhitespace) }
        ?: "bestauction.use"
    // Paper tests each semicolon-separated permission as an alternative.
    permission = "$node;auction.admin"
}

/** A form may still be open when the player loses their permission. */
internal fun Main.checkAuctionAccess(player: Player): Boolean {
    if (getCommand("auction")?.testPermissionSilent(player) == true) return true
    langManager.sendErrorMessage(player, "command.no_permission")
    return false
}
