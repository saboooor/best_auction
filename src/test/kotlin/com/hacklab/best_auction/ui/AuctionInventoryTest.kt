package com.hacklab.best_auction.ui

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.utils.LangManager
import com.hacklab.best_auction.ui.AuctionUI.*
import org.bukkit.command.PluginCommand
import com.hacklab.best_auction.ui.AuctionUI.Companion.PaginationSession
import com.hacklab.best_auction.ui.AuctionUI.Companion.SessionType
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.mockito.Mockito.*
import java.util.UUID
import kotlin.test.*

class AuctionInventoryTest {
    @Test
    fun shrinkingPagesAndInvalidRequestsStayInBounds() {
        fun bounds(size: Int, page: Int) = PageWindow(size, page).run { listOf(this.page, start, end) }
        assertEquals(listOf(0, 0, 0), bounds(0, 2))
        assertEquals(listOf(0, 0, 36), bounds(36, 1))
        assertEquals(listOf(1, 36, 37), bounds(37, Int.MAX_VALUE))
        assertEquals(listOf(0, 0, 36), bounds(37, -1))
    }

    @Test
    fun unrelatedInventoryDoesNotInterceptClicks() {
        val click = mock(InventoryClickEvent::class.java)
        val view = mock(InventoryView::class.java)
        val inventory = mock(Inventory::class.java)
        `when`(click.view).thenReturn(view)
        `when`(view.topInventory).thenReturn(inventory)
        `when`(view.title).thenReturn("All Blocks")
        AuctionUI().onInventoryClick(click)
        verify(click, never()).isCancelled = true
    }

    @Test
    fun onlyDragsTouchingTheAuctionAreCancelled() {
        val drag = mock(InventoryDragEvent::class.java)
        val view = mock(InventoryView::class.java)
        val top = mock(Inventory::class.java)
        val holder = AuctionInventory(UUID.randomUUID(), PaginationSession(SessionType.MY_BIDS), 1, listOf(42))
        `when`(drag.view).thenReturn(view)
        `when`(view.topInventory).thenReturn(top)
        `when`(top.holder).thenReturn(holder)
        `when`(top.size).thenReturn(54)
        `when`(drag.rawSlots).thenReturn(setOf(54, 55), setOf(0, 55))
        val ui = AuctionUI()
        ui.onInventoryDrag(drag)
        verify(drag, never()).isCancelled = true
        ui.onInventoryDrag(drag)
        verify(drag).isCancelled = true
    }

    @Test
    fun delayedClicksRequireTheSameViewAndCurrentCommandPermission() {
        val plugin = mock(Main::class.java)
        val command = mock(PluginCommand::class.java)
        val messages = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        val view = mock(InventoryView::class.java)
        val top = mock(Inventory::class.java)
        val holder = AuctionInventory(UUID.randomUUID(), PaginationSession(SessionType.MY_BIDS), 0, listOf(42))
        `when`(plugin.getCommand("auction")).thenReturn(command)
        `when`(plugin.langManager).thenReturn(messages)
        `when`(player.isOnline).thenReturn(true)
        `when`(player.openInventory).thenReturn(view)
        `when`(view.topInventory).thenReturn(top)
        `when`(top.holder).thenReturn(null, holder, holder)
        `when`(command.testPermissionSilent(player)).thenReturn(true, false)
        assertFalse(holder.canUse(player, plugin))
        assertTrue(holder.canUse(player, plugin))
        assertFalse(holder.canUse(player, plugin))
        verify(player).closeInventory()
        verify(messages).sendErrorMessage(player, "command.no_permission")
    }

    @Test
    fun bottomInventoryCannotSelectAnAuction() {
        val click = mock(InventoryClickEvent::class.java)
        val view = mock(InventoryView::class.java)
        val top = mock(Inventory::class.java)
        val player = mock(Player::class.java)
        val owner = UUID.randomUUID()
        val holder = AuctionInventory(owner, PaginationSession(SessionType.MY_BIDS), 1, listOf(42))
        `when`(click.view).thenReturn(view)
        `when`(click.whoClicked).thenReturn(player)
        `when`(player.uniqueId).thenReturn(owner)
        `when`(view.topInventory).thenReturn(top)
        `when`(top.holder).thenReturn(holder)
        `when`(top.size).thenReturn(54)
        `when`(click.rawSlot).thenReturn(54)
        AuctionUI().onInventoryClick(click)
        verify(click).isCancelled = true
        verify(click, never()).currentItem
    }
}
