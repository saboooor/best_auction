package com.hacklab.best_auction.managers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.commands.AuctionCommand
import com.hacklab.best_auction.economy.EconomyProvider
import com.hacklab.best_auction.utils.ItemUtils
import com.hacklab.best_auction.utils.LangManager
import com.hacklab.best_auction.utils.formatQuote
import org.bukkit.command.Command
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.mockito.Mockito.*
import kotlin.test.*

class ListingFeeTest {
    private val config = YamlConfiguration()

    @Test
    fun existingServersKeepStackRules() {
        for (stack in listOf(false, true)) {
            assertEquals(ItemUtils.calculateFee(3000, stack), listingFee(config, 3000, stack))
        }
    }

    @Test
    fun percentageModeRoundsDownAndClamps() {
        config.set("auction.listing_fee_mode", "percentage")
        config.set("auction.listing_fee_rate", 0.29)
        assertEquals(10L, listingFee(config, 1, false))
        assertEquals(29L, listingFee(config, 100, true))
        assertEquals(29L, listingFee(config, 103, false))
        assertEquals(1000L, listingFee(config, Long.MAX_VALUE, true))
        config.set("auction.min_listing_fee", 0)
        config.set("auction.listing_fee_rate", 0)
        assertEquals(0L, listingFee(config, 100, false))
    }

    @Test
    fun badConfigCannotProduceAnUnexpectedCharge() {
        config.set("auction.listing_fee_mode", "unknown")
        assertNull(listingFee(config, 500, true))
        config.set("auction.listing_fee_mode", "percentage")
        for (rate in listOf(-1, 1.5, "bad", Double.NaN, "1e-100000000")) {
            config.set("auction.listing_fee_rate", rate)
            assertNull(listingFee(config, 500, true))
        }
        config.set("auction.listing_fee_rate", 0.05)
        config.set("auction.max_listing_fee", Long.MAX_VALUE)
        assertNull(listingFee(config, 500, true))
        config.set("auction.max_listing_fee", 1000)
        config.set("auction.min_listing_fee", 1001)
        assertNull(listingFee(config, 500, true))
    }

    @Test
    fun manualPreviewUsesTheConfiguredSymbolWithoutRounding() {
        val plugin = mock(Main::class.java)
        val manager = mock(AuctionManager::class.java)
        val messages = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        val economy = mock(EconomyProvider::class.java)
        config.set("currency.use_vault_format", false)
        config.set("currency.currency_symbol", "£")
        `when`(plugin.config).thenReturn(config)
        `when`(plugin.getEconomyProvider()).thenReturn(economy)
        `when`(plugin.auctionManager).thenReturn(manager)
        `when`(plugin.langManager).thenReturn(messages)
        `when`(manager.quoteFee(player, 100000L)).thenReturn(1001L)
        AuctionCommand(plugin).onCommand(player, mock(Command::class.java), "ah", arrayOf("fee", "100000"))
        verify(messages).sendInfoMessage(player, "auction.fee_preview", "£1001")
        verifyNoInteractions(economy)
    }

    @Test
    fun quotesSurviveAProviderFailureAndRespectManualNames() {
        val plugin = mock(Main::class.java)
        val economy = mock(EconomyProvider::class.java)
        `when`(plugin.config).thenReturn(config)
        `when`(plugin.getEconomyProvider()).thenReturn(economy)
        `when`(economy.format(1001.0)).thenThrow(IllegalStateException("offline"))
        assertEquals("1001", plugin.formatQuote(1001))
        config.set("currency.use_vault_format", false)
        `when`(economy.currencyNamePlural()).thenReturn("tokens")
        assertEquals("1001 tokens", plugin.formatQuote(1001))
    }

    @Test
    fun previewNeverCallsTheListingPath() {
        val plugin = mock(Main::class.java)
        val manager = mock(AuctionManager::class.java)
        val messages = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        `when`(plugin.auctionManager).thenReturn(manager)
        `when`(plugin.langManager).thenReturn(messages)
        `when`(plugin.config).thenReturn(config)
        `when`(manager.quoteFee(player, 500L)).thenReturn(25L)
        AuctionCommand(plugin).onCommand(player, mock(Command::class.java), "ah", arrayOf("fee", "500"))
        verify(manager).quoteFee(player, 500L)
        verifyNoMoreInteractions(manager)
        verify(messages).sendInfoMessage(player, "auction.fee_preview", "25")
    }
}
