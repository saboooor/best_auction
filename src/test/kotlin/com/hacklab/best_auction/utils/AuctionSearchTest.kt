package com.hacklab.best_auction.utils

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Keyed
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import org.bukkit.inventory.meta.ItemMeta
import org.mockito.Mockito.*
import kotlin.test.*

class AuctionSearchTest {
    private val item = mock(ItemStack::class.java)
    private val meta = mock(ItemMeta::class.java)

    @BeforeTest
    fun setup() {
        `when`(item.type).thenReturn(Material.DIAMOND_SWORD)
        `when`(item.itemMeta).thenReturn(meta)
    }

    @Test
    fun ordinaryMaterialMatchesSkipMetadata() {
        assertTrue(AuctionSearch.matches(item, "  Diamond  Sword "))
        assertTrue(AuctionSearch.matches(item, "MOND_sW"))
        verify(item, never()).itemMeta
    }

    @Test
    fun plainTermsStillSearchStyledNamesAndUnknownPrefixesLiterally() {
        `when`(meta.displayName()).thenReturn(Component.text("Quest: Golden", NamedTextColor.GOLD)
            .append(Component.text(" Blade")))
        assertTrue(AuctionSearch.matches(item, "quest: golden_blade"))
        assertFalse(AuctionSearch.matches(item, "lore:golden blade"))
    }

    @Test
    fun loreUsesOnlyTheOriginalPlainTextLines() {
        `when`(meta.lore()).thenReturn(listOf(Component.text("North  Sea", NamedTextColor.BLUE),
            Component.text("Treasure")))
        assertTrue(AuctionSearch.matches(item, "LORE: north_sea"))
        assertFalse(AuctionSearch.matches(item, "lore:sea treasure"))
        assertFalse(AuctionSearch.matches(item, "lore:diamond"))
        assertFalse(AuctionSearch.matches(item, "lore: "))
        assertFalse(AuctionSearch.matches(item, "treasure"))
    }

    @Test
    fun normalAndBookStoredEnchantmentsAcceptNamesAndNamespaces() {
        // Stand in for Paper's server-backed registry using just the Keyed contract.
        val fire = Keyed { NamespacedKey.minecraft("fire_aspect") }
        val custom = Keyed { NamespacedKey.fromString("quest:fast_digging")!! }
        doReturn(mapOf(fire to 2)).`when`(meta).enchants
        assertTrue(AuctionSearch.matches(item, "enchant:Fire Aspect"))
        assertTrue(AuctionSearch.matches(item, "enchant:minecraft:fire_aspect"))
        assertFalse(AuctionSearch.matches(item, "enchant:mine"))
        assertFalse(AuctionSearch.matches(item, "enchant:"))
        val book = mock(EnchantmentStorageMeta::class.java)
        `when`(item.itemMeta).thenReturn(book)
        doReturn(mapOf(custom to 3)).`when`(book).storedEnchants
        assertTrue(AuctionSearch.matches(item, "ENCHANT: fast_dig"))
        assertTrue(AuctionSearch.matches(item, "enchant:quest:fast digging"))
        assertFalse(AuctionSearch.matches(item, "enchant:minecraft:fast_digging"))
        assertFalse(AuctionSearch.matches(item, "enchant:fire"))
    }
}
