package com.hacklab.best_auction.commands

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.Server
import org.bukkit.command.Command
import org.bukkit.entity.Player
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.scheduler.BukkitScheduler
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.mockito.Mockito.*
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class AuctionHistoryTest {
    private val file = Files.createTempFile("history", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val seller = UUID.randomUUID()
    private val now = LocalDateTime.of(2026, 1, 1, 0, 0)

    @BeforeTest
    fun setup() {
        transaction(db) { SchemaUtils.create(AuctionItems) }
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun listing(owner: UUID = seller, active: Boolean = false, sold: Boolean = false,
                        date: LocalDateTime = now) = AuctionItems.insertAndGetId {
        it[sellerUuid] = owner.toString()
        it[sellerName] = "SameName"
        it[itemData] = "old data"
        it[category] = "FOOD"
        it[quantity] = 4
        it[startPrice] = 12
        it[currentPrice] = 15
        it[listingFee] = 1
        it[createdAt] = date
        it[expiresAt] = date.plusDays(1)
        it[isActive] = active
        it[isSold] = sold
    }.value

    @Test
    fun onlyOwnClosedListingsAppearInOrderOfListingDate() {
        transaction(db) {
            val sold = listing(sold = true)
            val unsold = listing(date = now.minusDays(1))
            listing(active = true)
            listing(UUID.randomUUID())
            val page = sellerHistory(seller, 1)
            assertEquals(listOf(sold, unsold), page.entries.map { it.id })
            assertEquals(listOf(true, false), page.entries.map { it.sold })
            assertEquals(4, page.entries.first().quantity)
            assertTrue(sellerHistory(UUID.randomUUID(), 1).entries.isEmpty())
        }
    }

    @Test
    fun tiedTimesAreStableAndLargePageNumbersClampToLastPage() {
        transaction(db) {
            val ids = List(9) { listing() }.reversed()
            val first = sellerHistory(seller, 1)
            val last = sellerHistory(seller, Int.MAX_VALUE)
            assertEquals(2, first.pages)
            assertEquals(2, last.page)
            assertEquals(8, first.entries.size)
            assertEquals(ids, (first.entries + last.entries).map { it.id })
        }
    }

    @Test
    fun damagedItemDataStillShowsTheSaleAndOfflinePlayersGetNoLateMessage() {
        val id = transaction(db) { listing(sold = true) }
        val plugin = mock(Main::class.java)
        val server = mock(Server::class.java)
        val scheduler = mock(BukkitScheduler::class.java)
        val lang = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        `when`(plugin.langManager).thenReturn(lang)
        `when`(plugin.server).thenReturn(server)
        `when`(server.scheduler).thenReturn(scheduler)
        `when`(player.uniqueId).thenReturn(seller)
        `when`(player.isOnline).thenReturn(true, false)
        `when`(lang.getMessage(player, "history.unknown")).thenReturn("Unknown item")
        `when`(lang.getMessage(player, "history.sold")).thenReturn("Sold")
        doAnswer { it.getArgument<Runnable>(1).run(); null }.`when`(scheduler)
            .runTaskAsynchronously(eq(plugin), any(Runnable::class.java))
        doAnswer { it.getArgument<Runnable>(1).run(); null }.`when`(scheduler)
            .runTask(eq(plugin), any(Runnable::class.java))

        repeat(2) { showAuctionHistory(plugin, player, 1) }
        verify(lang).sendInfoMessage(player, "history.header", "1", "1")
        verify(lang).sendMessage(player, "history.entry", id.toString(), "4", "Unknown item", "2026-01-01", "Sold")
    }

    @Test
    fun shutdownCanRejectTheHistoryCallback() {
        val plugin = mock(Main::class.java)
        val server = mock(Server::class.java)
        val scheduler = mock(BukkitScheduler::class.java)
        val player = mock(Player::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(server.scheduler).thenReturn(scheduler)
        `when`(player.uniqueId).thenReturn(seller)
        doAnswer { it.getArgument<Runnable>(1).run(); null }.`when`(scheduler)
            .runTaskAsynchronously(eq(plugin), any(Runnable::class.java))
        doThrow(IllegalPluginAccessException("Plugin disabled")).`when`(scheduler)
            .runTask(eq(plugin), any(Runnable::class.java))

        showAuctionHistory(plugin, player, 1)
        verify(plugin, never()).langManager
    }

    @Test
    fun invalidPageNeverStartsAQuery() {
        val plugin = mock(Main::class.java)
        val lang = mock(LangManager::class.java)
        val player = mock(Player::class.java)
        val command = mock(Command::class.java)
        `when`(plugin.langManager).thenReturn(lang)
        val handler = AuctionCommand(plugin)
        for (value in listOf("0", "-7", "a", "123456789012")) {
            handler.onCommand(player, command, "ah", arrayOf("history", value))
        }
        verify(lang, times(4)).sendErrorMessage(player, "history.usage")
        verify(plugin, never()).server
        assertEquals(listOf("history"), handler.onTabComplete(player, command, "ah", arrayOf("His")))
    }
}
