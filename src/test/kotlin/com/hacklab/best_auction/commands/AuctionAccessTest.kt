package com.hacklab.best_auction.commands

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.command.PluginCommand
import org.bukkit.entity.Player
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.configuration.file.YamlConfiguration
import org.mockito.Mockito.*
import kotlin.test.*

class AuctionAccessTest {
    private val config = YamlConfiguration()
    private val sender = mock(CommandSender::class.java)

    private fun command() = object : Command("auction") {
        override fun execute(sender: CommandSender, commandLabel: String, args: Array<out String>) = true
    }.apply { configureAuctionAccess(config) }

    @Test
    fun openByDefault() {
        assertTrue(command().testPermissionSilent(sender))
        config.set("permissions.require_permission", false)
        config.set("permissions.base_permission", "market.access")
        assertTrue(command().testPermissionSilent(sender))
        verifyNoInteractions(sender)
    }

    @Test
    fun paperChecksCustomNodeOrAdminOnEveryInvocation() {
        config.set("permissions.require_permission", true)
        config.set("permissions.base_permission", " market.access ")
        val command = command()
        assertFalse(command.testPermissionSilent(sender))
        `when`(sender.hasPermission("bestauction.use")).thenReturn(true)
        assertFalse(command.testPermissionSilent(sender))
        `when`(sender.hasPermission("market.access")).thenReturn(true, false)
        assertTrue(command.testPermissionSilent(sender))
        assertFalse(command.testPermissionSilent(sender))
        `when`(sender.hasPermission("auction.admin")).thenReturn(true)
        assertTrue(command.testPermissionSilent(sender))
    }

    @Test
    fun delayedActionsRecheckAccessBeforeSpendingOrCollecting() {
        val plugin = mock(Main::class.java)
        val player = mock(Player::class.java)
        val command = mock(PluginCommand::class.java)
        val messages = mock(LangManager::class.java)
        `when`(plugin.getCommand("auction")).thenReturn(command)
        `when`(plugin.langManager).thenReturn(messages)
        `when`(command.testPermissionSilent(player)).thenReturn(true, false)

        assertTrue(plugin.checkAuctionAccess(player))
        assertFalse(plugin.checkAuctionAccess(player))
        verify(messages).sendErrorMessage(player, "command.no_permission")
    }

    @Test
    fun missingOrMalformedNodesCannotOpenAccess() {
        config.set("permissions.require_permission", true)
        for (node in listOf(null, "  ", "bad node", "market.access;other")) {
            config.set("permissions.base_permission", node)
            assertEquals("bestauction.use;auction.admin", command().permission)
            assertFalse(command().testPermissionSilent(sender))
        }
        `when`(sender.hasPermission("bestauction.use")).thenReturn(true)
        assertTrue(command().testPermissionSilent(sender))
    }
}
