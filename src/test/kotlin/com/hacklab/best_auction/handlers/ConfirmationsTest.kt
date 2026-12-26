package com.hacklab.best_auction.handlers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.handlers.BidHandler.*
import com.hacklab.best_auction.managers.AuctionManager
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerQuitEvent
import org.mockito.Mockito.*
import java.time.Duration
import java.util.UUID
import kotlin.test.*

class ConfirmationsTest {
    private val owner = UUID.randomUUID()

    @Test
    fun lastPromptWinsOncePerPlayer() {
        val other = UUID.randomUUID()
        val actions = Confirmations()
        actions.start(owner, CancellationSession(1))
        actions.start(other, BuyoutSession(2, 100))
        actions.start(owner, BuyoutSession(3, 200))
        assertEquals(BuyoutSession(3, 200), actions.take(owner))
        assertNull(actions.take(owner))
        assertEquals(BuyoutSession(2, 100), actions.take(other))
    }

    @Test
    fun stalePromptCannotBeConfirmed() {
        var time = 0L
        val actions = Confirmations { time }
        actions.start(owner, BuyoutSession(2, 100))
        time += Duration.ofMinutes(5).toNanos()
        assertNull(actions.take(owner))
        actions.start(owner, CancellationSession(3))
        assertEquals(CancellationSession(3), actions.take(owner))
    }

    @Test
    fun switchingToDialogInputInvalidatesEarlierConfirmations() {
        val plugin = mock(Main::class.java)
        val auctions = mock(AuctionManager::class.java)
        val messages = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        `when`(plugin.auctionManager).thenReturn(auctions)
        `when`(plugin.langManager).thenReturn(messages)
        `when`(player.uniqueId).thenReturn(owner)
        val handler = BidHandler(plugin)
        handler.startCancellation(player, 1)
        handler.clearPending(player)
        handler.handleConfirmCommand(player)
        handler.startBuyout(player, 2, 100)
        handler.clearPending(player)
        handler.handleConfirmCommand(player)
        verifyNoInteractions(auctions)
        verify(messages, times(2)).sendErrorMessage(player, "general.no_pending_confirmation")
    }

    @Test
    fun quittingDiscardsPendingBuyout() {
        val plugin = mock(Main::class.java)
        val auctions = mock(AuctionManager::class.java)
        val messages = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        val event = mock(PlayerQuitEvent::class.java)
        `when`(plugin.auctionManager).thenReturn(auctions)
        `when`(plugin.langManager).thenReturn(messages)
        `when`(player.uniqueId).thenReturn(owner)
        `when`(event.player).thenReturn(player)
        val handler = BidHandler(plugin)
        handler.startBuyout(player, 2, 100)
        handler.onPlayerQuit(event)
        handler.handleConfirmCommand(player)
        verifyNoInteractions(auctions)
        verify(messages).sendErrorMessage(player, "general.no_pending_confirmation")
    }
}
