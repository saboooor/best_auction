package com.hacklab.best_auction.managers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import com.hacklab.best_auction.economy.EconomyProvider
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.mockito.Mockito.*
import java.util.UUID
import java.util.logging.Logger
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.*

class BidEscrowTest {
    private val file = Files.createTempFile("escrow", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val itemId = transaction(db) {
        SchemaUtils.create(AuctionItems, Bids)
        AuctionItems.insertAndGetId {
            it[sellerUuid] = "seller"
            it[sellerName] = "Seller"
            it[itemData] = "item"
            it[category] = "FOOD"
            it[startPrice] = 20
            it[currentPrice] = 20
            it[listingFee] = 0
            it[expiresAt] = LocalDateTime.now().plusDays(1)
        }.value
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun price() = transaction(db) { AuctionItems.selectAll().single()[AuctionItems.currentPrice] }

    @Test
    fun raisesOnlyChargeTheDifferenceEvenWhenOutbid() {
        val debits = mutableListOf<Long>()
        transaction(db) {
            replaceBid(itemId, "a", "A", 25, "vault:A") { debits.add(it) }
            replaceBid(itemId, "b", "B", 30, "vault:A") { debits.add(it) }
            replaceBid(itemId, "a", "A", 35, "vault:A") { debits.add(it) }
            assertEquals(2L, Bids.selectAll().count())
        }
        assertEquals(listOf(25L, 30L, 10L), debits)
        assertEquals(35L, price())
    }

    @Test
    fun failedRaisePreservesTheBidAndPrice() {
        transaction(db) { replaceBid(itemId, "a", "A", 25, "vault:A") { true } }
        assertFalse(transaction(db) { replaceBid(itemId, "a", "A", 30, "vault:A") { false } })
        assertEquals(25L, price())
        transaction(db) { assertEquals(25L, Bids.selectAll().single()[Bids.bidAmount]) }
    }

    @Test
    fun uncertainWithdrawalDoesNotLoseAnExistingBidOrRetryPayment() {
        TransactionManager.defaultDatabase = db
        val player = mock(Player::class.java)
        val id = UUID.randomUUID()
        `when`(player.uniqueId).thenReturn(id)
        `when`(player.name).thenReturn("Bidder")
        val plugin = mock(Main::class.java)
        val lang = mock(LangManager::class.java)
        `when`(plugin.logger).thenReturn(Logger.getAnonymousLogger())
        `when`(plugin.langManager).thenReturn(lang)
        `when`(plugin.config).thenReturn(YamlConfiguration())
        val provider = mock(EconomyProvider::class.java)
        `when`(provider.name).thenReturn("A")
        `when`(provider.has(player, 5.0)).thenReturn(true)
        `when`(provider.withdrawPlayer(player, 5.0)).thenThrow(IllegalStateException("Disconnected"))
        val auctions = AuctionManager(plugin, provider, mock(CloudEventManager::class.java)) { it[AuctionItems.itemData] == "item" }
        transaction(db) { replaceBid(itemId, id.toString(), "Bidder", 25, "vault:A") { true } }

        assertFalse(auctions.placeBid(player, itemId, 30))
        verify(provider).withdrawPlayer(player, 5.0)
        verify(provider, never()).depositPlayer(player, 5.0)
        verify(lang).sendErrorMessage(player, "auction.bid_payment_uncertain")
        assertEquals(25L, price())
        transaction(db) { assertEquals(25L, Bids.selectAll().single()[Bids.bidAmount]) }
    }

    @Test
    fun rejectedRefundKeepsTheBidAndSuccessfulRefundRestoresNextPrice() {
        transaction(db) {
            replaceBid(itemId, "a", "A", 25, "vault:A") { true }
            replaceBid(itemId, "b", "B", 30, "vault:A") { true }
        }
        assertFailsWith<IllegalStateException> {
            transaction(db) { refundBid(AuctionItems.selectAll().single(), "b") { false } }
        }
        assertEquals(30L, price())
        fun cancel(name: String) = transaction(db) { refundBid(AuctionItems.selectAll().single(), name) { true } }
        assertEquals(30L, cancel("b"))
        assertEquals(25L, price())
        assertNull(cancel("b"))
        assertEquals(25L, cancel("a"))
        assertEquals(20L, price())
    }

    @Test
    fun lateRollbackCompensatesOnlyTheConfirmedIncrease() {
        val restored = mutableListOf<Long>()
        var sent = false
        transaction(db) { replaceBid(itemId, "a", "A", 25, "vault:A", { restored.add(it) }) { true } }
        assertFailsWith<IllegalStateException> {
            transaction(db) {
                replaceBid(itemId, "a", "A", 40, "vault:A", { restored.add(it) }) { true }
                onBidOutcome(onCommit = { sent = true })
                error("later write failed")
            }
        }
        transaction(db) { replaceBid(itemId, "a", "A", 50, "vault:A", { restored.add(it) }) { false } }
        assertEquals(listOf(15L), restored)
        assertFalse(sent)
        assertEquals(25L, price())
    }

    @Test
    fun lateRollbackReversesAConfirmedRefundOnce() {
        val reversed = mutableListOf<Long>()
        transaction(db) { replaceBid(itemId, "a", "A", 25, "vault:A") { true } }
        transaction(db) {
            refundBid(AuctionItems.selectAll().single(), "a", { reversed.add(it) }) { true }
            rollback()
            rollback()
        }
        assertEquals(listOf(25L), reversed)
        assertEquals(25L, price())
        transaction(db) { assertEquals(25L, Bids.selectAll().single()[Bids.bidAmount]) }
    }

    @Test
    fun successRunsOnlyOnceAndCannotBeReversedByALaterRollback() {
        var sent = 0
        transaction(db) {
            replaceBid(itemId, "a", "A", 25, "vault:A", { fail("Already committed") }) { true }
            onBidOutcome(onCommit = { sent++ })
            assertEquals(0, sent)
            commit()
            rollback()
        }
        assertEquals(1, sent)
        assertEquals(25L, price())
    }
}
