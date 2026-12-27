package com.hacklab.best_auction.utils

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.economy.EconomyProvider
import org.bukkit.configuration.file.YamlConfiguration
import org.mockito.Mockito.*
import kotlin.test.*

class PriceDisplayTest {
    @Test
    fun aOneUnitRaiseIsAlwaysVisible() {
        for (current in listOf(1_000L, 10_000L, 999_999L, 1_000_000L, 1_000_000_000L, 9_007_199_254_740_990L)) {
            assertNotEquals(ItemUtils.formatPrice(current), ItemUtils.formatPrice(current + 1))
        }
        assertEquals("1001", ItemUtils.formatPrice(1001))
        assertEquals("1000001", ItemUtils.formatPrice(1000001))
    }

    @Test
    fun abbreviationsRepresentExactWholeAmounts() {
        assertEquals("999", ItemUtils.formatPrice(999))
        assertEquals("1.25K", ItemUtils.formatPrice(1250))
        assertEquals("3.5M", ItemUtils.formatPrice(3_500_000))
        assertEquals("2B", ItemUtils.formatPrice(2_000_000_000))
        assertEquals("1.01B", ItemUtils.formatPrice(1_010_000_000))
        assertEquals(Long.MAX_VALUE.toString(), ItemUtils.formatPrice(Long.MAX_VALUE))
    }

    @Test
    fun minimumBidMessageIncludesCurrencyOnlyOnce() {
        val messages = requireNotNull(javaClass.getResourceAsStream("/lang/en.yml")).reader().use {
            YamlConfiguration.loadConfiguration(it)
        }
        val template = assertNotNull(messages.getString("auction.bid_too_low_formatted"))
        for (price in listOf(ItemUtils.formatPriceWithCurrency(1001, null), "£1001")) {
            assertEquals("Bid amount too low! Minimum bid: $price", java.text.MessageFormat.format(template, price))
        }
    }

    @Test
    fun providerKeepsCurrencyPlacementAndNoStrayFractionalDigits() {
        val provider = mock(EconomyProvider::class.java)
        `when`(provider.format(1500.0)).thenReturn("$1500.00", "$1,500.00", "1.500,00 EUR", "1\u202F500 coins")
        for (expected in listOf("$1.5K", "$1.5K", "1.5K EUR", "1.5K coins")) {
            assertEquals(expected, ItemUtils.formatPriceWithCurrency(1500, provider))
        }
        `when`(provider.format(1501.0)).thenReturn("$1,501.00")
        assertEquals("$1,501.00", ItemUtils.formatPriceWithCurrency(1501, provider))
    }

    @Test
    fun manualAndUnavailableProvidersUseTheSameExactAmount() {
        val plugin = mock(Main::class.java)
        val config = YamlConfiguration()
        `when`(plugin.config).thenReturn(config)
        val provider = mock(EconomyProvider::class.java)
        `when`(provider.format(1001.0)).thenThrow(IllegalStateException())
        assertEquals("1001 gil", ItemUtils.formatPriceWithCurrency(1001, provider))
        `when`(provider.format(2000.0)).thenReturn("not available")
        `when`(provider.currencyNamePlural()).thenReturn("tokens")
        assertEquals("2K tokens", ItemUtils.formatPriceWithCurrency(2000, provider))
        config.set("currency.use_vault_format", false)
        config.set("currency.currency_symbol", "¤")
        assertEquals("¤2K", ItemUtils.formatPriceWithCurrency(2000, provider, plugin))
        assertEquals("¤1001", ItemUtils.formatPriceWithCurrency(1001, null, plugin))
    }
}
