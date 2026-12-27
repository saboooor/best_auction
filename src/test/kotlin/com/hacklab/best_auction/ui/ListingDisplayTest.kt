package com.hacklab.best_auction.ui

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.data.AuctionItem
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.Material
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta
import org.mockito.Mockito.*
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class ListingDisplayTest {
    private val original = mock(ItemStack::class.java)
    private val display = mock(ItemStack::class.java)
    private val meta = mock(ItemMeta::class.java)
    private val player = mock(Player::class.java)
    private val plugin = mock(Main::class.java)
    private val now = LocalDateTime.now()
    private val listing = AuctionItem(7, UUID.randomUUID(), "Alex", original, 10, 50, 20,
        "FOOD", 1, now, now.plusHours(3), playerBidAmount = 20)

    @BeforeTest
    fun setup() {
        val messages = mock(LangManager::class.java) { invocation ->
            invocation.arguments.filterIsInstance<String>().firstOrNull() ?: ""
        }
        `when`(plugin.langManager).thenReturn(messages)
        `when`(plugin.config).thenReturn(YamlConfiguration())
        `when`(original.clone()).thenReturn(display)
        `when`(display.itemMeta).thenReturn(meta)
        `when`(display.type).thenReturn(Material.GOLDEN_APPLE)
        `when`(meta.hasDisplayName()).thenReturn(true)
        `when`(meta.displayName).thenReturn("Special")
        `when`(player.uniqueId).thenReturn(UUID.randomUUID())
    }

    private fun render(item: AuctionItem = listing, myBid: Boolean = false): String {
        assertSame(display, AuctionUI.createAuctionDisplayItem(item, player, plugin, myBid))
        verify(original, never()).itemMeta
        verify(display).itemMeta
        verify(meta).setDisplayName("§6Special")
        return mockingDetails(meta).invocations.single { it.method.name == "setLore" }.arguments[0].toString()
    }

    @Test
    fun browsingKeepsNameAndBuyoutWithoutBidActions() {
        val lore = render()
        assertContains(lore, "Golden Apple")
        assertContains(lore, "Special")
        assertContains(lore, "ui.click_to_buyout")
        assertFalse("ui.your_bid" in lore)
    }

    @Test
    fun ownListingShowsCancellationOnly() {
        val lore = render(listing.copy(sellerUuid = player.uniqueId))
        assertContains(lore, "ui.click_to_cancel")
        assertFalse("ui.click_to_bid" in lore)
    }

    @Test
    fun bidPageShowsStatusAndChangeAction() {
        val lore = render(myBid = true)
        assertContains(lore, "ui.winning_bid")
        assertContains(lore, "ui.click_to_change_bid")
        assertContains(lore, "ID: 7")
    }
}
