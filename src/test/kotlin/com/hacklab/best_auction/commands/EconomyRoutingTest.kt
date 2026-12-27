package com.hacklab.best_auction.commands

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.economy.EconomyProvider
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.Server
import org.bukkit.command.Command
import org.bukkit.entity.Player
import org.mockito.Mockito.*
import kotlin.test.*

class EconomyRoutingTest {
    private val plugin = mock(Main::class.java)
    private val server = mock(Server::class.java)
    private val player = mock(Player::class.java)
    private val other = mock(Player::class.java)
    private val command = mock(Command::class.java)
    private val handler = AuctionCommand(plugin)

    @BeforeTest
    fun setup() {
        `when`(player.name).thenReturn("Alex")
        `when`(other.name).thenReturn("Ali")
        `when`(plugin.server).thenReturn(server)
        doReturn(listOf(player, other)).`when`(server).onlinePlayers
    }

    private fun complete(vararg args: String) = handler.onTabComplete(player, command, "ah", args)

    @Test
    fun aliasesKeepPlayerFilteringAndPermissions() {
        assertEquals(emptyList(), complete())
        for (alias in listOf("send", "pay")) assertEquals(listOf("Ali"), complete(alias, "aL"))
        assertEquals(emptyList(), complete("bal", ""))
        assertEquals(emptyList(), complete("cloud", ""))
        `when`(player.hasPermission("auction.admin")).thenReturn(true)
        for (alias in listOf("bal", "balance", "money")) {
            assertEquals(listOf("Alex", "Ali"), complete(alias, "AL"))
        }
        assertEquals(listOf("force"), complete("cloud", "SYNC", "f"))
    }

    @Test
    fun balanceAliasesIgnoreOtherTargetsForNonAdmins() {
        val economy = mock(EconomyProvider::class.java)
        val messages = mock(LangManager::class.java)
        `when`(plugin.getEconomyProvider()).thenReturn(economy)
        `when`(plugin.langManager).thenReturn(messages)
        `when`(economy.format(0.0)).thenReturn("0 gil")
        `when`(messages.getMessage(player, "economy.balance_self", "0 gil")).thenReturn("Balance")
        for (alias in listOf("balance", "bal", "money")) {
            handler.onCommand(player, command, "ah", arrayOf(alias, "Ali"))
        }
        verify(economy, times(3)).getBalance(player)
        verify(player, times(3)).sendMessage("Balance")
    }
}
