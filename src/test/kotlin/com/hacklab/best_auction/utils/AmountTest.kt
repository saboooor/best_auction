package com.hacklab.best_auction.utils

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.commands.AuctionCommand
import com.hacklab.best_auction.managers.AuctionManager
import org.bukkit.command.Command
import org.bukkit.entity.Player
import org.mockito.Mockito.*
import kotlin.test.*

class AmountTest {
    @Test
    fun parsesWholeUnitsWithoutRounding() {
        assertEquals(1001L, ItemUtils.parseAmount("1.001k"))
        assertEquals(1500000L, ItemUtils.parseAmount(" 1.5 M "))
        assertEquals(1L, ItemUtils.parseAmount(".000000001b"))
        assertEquals(1234567L, ItemUtils.parseAmount("1,234,567"))
        assertEquals(1234567L, ItemUtils.parseAmount("1 234 567"))
        assertEquals(9007199254740991L, ItemUtils.parseAmount("9007199254740991"))
    }

    @Test
    fun rejectsTyposOverflowAndFractionalUnits() {
        for (input in listOf("1" + ",000".repeat(8000), "", "-1", "1 2", "1,,000", "1,00", "1.2", "1.0001k", "1e90m",
            "NaNk", "Infinityb", "9007199254740993", "999999999999999999999b")) {
            assertNull(ItemUtils.parseAmount(input), input)
        }
    }

    @Test
    fun invalidBuyoutCannotSilentlyCreateAListing() {
        val plugin = mock(Main::class.java)
        val auctions = mock(AuctionManager::class.java)
        val messages = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        val command = mock(Command::class.java)
        `when`(plugin.auctionManager).thenReturn(auctions)
        `when`(plugin.langManager).thenReturn(messages)
        val handler = AuctionCommand(plugin)
        handler.onCommand(player, command, "ah", arrayOf("sell", "10", "oops"))
        verify(messages).sendErrorMessage(player, "auction.invalid_buyout")
        verifyNoInteractions(auctions)
        handler.onCommand(player, command, "ah", arrayOf("sell", "10"))
        verify(auctions).listItem(player, 10L, null)
    }
}
