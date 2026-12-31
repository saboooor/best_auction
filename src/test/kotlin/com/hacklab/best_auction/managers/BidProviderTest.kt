package com.hacklab.best_auction.managers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.*
import com.hacklab.best_auction.economy.EconomyProvider
import com.hacklab.best_auction.economy.InternalEconomy
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.mockito.Mockito.*
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import java.util.logging.Logger
import kotlin.test.*

class BidProviderTest {
    private val file = Files.createTempFile("bid-provider", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val deadline = LocalDateTime.now().plusHours(1)
    private val seller = UUID.randomUUID()
    private val player = bidder("Bidder")
    private val other = bidder("Other")
    private val lang = mock(LangManager::class.java)
    private val plugin = mock(Main::class.java).also {
        `when`(it.logger).thenReturn(Logger.getAnonymousLogger())
        `when`(it.langManager).thenReturn(lang)
        `when`(it.config).thenReturn(YamlConfiguration().apply { set("auction.notify_on_outbid", false) })
    }
    private val original = InternalEconomy(plugin)
    private val fallback = mock(EconomyProvider::class.java).also {
        `when`(it.name).thenReturn("Fallback")
    }
    private val id = transaction(db) {
        SchemaUtils.create(AuctionItems, Bids, MailBox, AuctionCredits, PlayerBalances)
        AuctionItems.insertAndGetId {
            it[sellerUuid] = seller.toString()
            it[sellerName] = "Seller"
            it[itemData] = "original bytes"
            it[category] = "FOOD"
            it[startPrice] = 20
            it[currentPrice] = 20
            it[buyoutPrice] = 100
            it[listingFee] = 0
            it[expiresAt] = deadline
        }.value
    }

    private fun bidder(name: String) = mock(Player::class.java).also {
        `when`(it.uniqueId).thenReturn(UUID.randomUUID())
        `when`(it.name).thenReturn(name)
    }

    private fun manager(economy: EconomyProvider) =
        AuctionManager(plugin, economy, mock(CloudEventManager::class.java)) { it[AuctionItems.itemData] == "original bytes" }

    @BeforeTest
    fun start() {
        TransactionManager.defaultDatabase = db
        assertTrue(manager(original).placeBid(player, id, 25))
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    @Test
    fun cannotRaiseChallengeOrBuyOutAnAuctionFundedByAnotherProvider() {
        val auctions = manager(fallback)
        assertFalse(auctions.placeBid(player, id, 30))
        assertFalse(auctions.placeBid(other, id, 45))
        assertFalse(auctions.placeBid(other, id, 100))
        verify(fallback).name
        verifyNoMoreInteractions(fallback)
        verify(lang, times(2)).sendErrorMessage(other, "auction.bid_economy_unavailable")
        assertTrue(manager(original).placeBid(player, id, 30))
        assertEquals(970.0, original.getBalance(player))
    }

    @Test
    fun cancellationUsesTheOriginalProviderUntilTheLastBidIsRefunded() {
        val auctions = manager(original)
        val replacement = manager(fallback)
        assertTrue(auctions.placeBid(other, id, 40))
        assertFalse(replacement.cancelPlayerBid(player, id))
        verify(fallback, never()).depositPlayer(player, 25.0)
        verify(lang).sendErrorMessage(player, "auction.bid_economy_unavailable")
        assertTrue(auctions.cancelPlayerBid(other, id))
        assertFalse(replacement.placeBid(other, id, 45))
        assertTrue(auctions.cancelPlayerBid(player, id))
        assertEquals(1000.0, original.getBalance(player))
        `when`(fallback.has(other, 45.0)).thenReturn(true)
        `when`(fallback.withdrawPlayer(other, 45.0)).thenReturn(true)
        assertTrue(replacement.placeBid(other, id, 45))
        verify(fallback).withdrawPlayer(other, 45.0)
    }

    @Test
    fun aRejectedFirstWithdrawalLeavesTheListingUnbound() {
        assertTrue(manager(original).cancelPlayerBid(player, id))
        `when`(fallback.has(other, 30.0)).thenReturn(true)
        assertFalse(manager(fallback).placeBid(other, id, 30))
        verify(fallback).withdrawPlayer(other, 30.0)
        transaction {
            assertNull(AuctionItems.selectAll().single()[AuctionItems.bidProvider])
            assertTrue(Bids.selectAll().empty())
        }
        assertTrue(manager(original).placeBid(player, id, 25))
        assertEquals(975.0, original.getBalance(player))
    }

    @Test
    fun aVaultBidCannotMoveToAnotherVaultOrTheInternalFallback() {
        placeVaultBid()

        val another = mock(EconomyProvider::class.java)
        `when`(another.name).thenReturn("Another")
        assertFalse(manager(another).cancelPlayerBid(other, id))
        assertFalse(manager(original).placeBid(player, id, 60))
        assertEquals(1000.0, original.getBalance(player))
        val sale = assertNotNull(settleExpired(id, deadline, "internal") { true })
        assertEquals("vault:Fallback", sale.provider)
        transaction { assertEquals("vault:Fallback", AuctionCredits.selectAll().single()[AuctionCredits.provider]) }
    }

    private fun placeVaultBid(): AuctionManager {
        assertTrue(manager(original).cancelPlayerBid(player, id))
        `when`(fallback.has(other, 45.0)).thenReturn(true)
        `when`(fallback.withdrawPlayer(other, 45.0)).thenReturn(true)
        return manager(fallback).also { assertTrue(it.placeBid(other, id, 45)) }
    }

    @Test
    fun unreadableItemsBlockNewChargesButDoNotBlockRefunds() {
        val auctions = placeVaultBid()
        transaction { AuctionItems.update { it[itemData] = "unreadable" } }
        clearInvocations(fallback)

        assertFalse(auctions.placeBid(other, id, 50))
        assertFalse(auctions.placeBid(player, id, 100))
        verifyNoInteractions(fallback)
        verify(lang).sendErrorMessage(other, "auction.item_unavailable", id.toString())
        verify(lang).sendErrorMessage(player, "auction.item_unavailable", id.toString())

        `when`(fallback.depositPlayer(other, 45.0)).thenReturn(true)
        assertTrue(auctions.cancelPlayerBid(other, id))
        verify(fallback).depositPlayer(other, 45.0)
    }

    @Test
    fun aDisconnectAfterTheDepositCannotPayTheBidTwice() {
        val auctions = placeVaultBid()
        `when`(fallback.depositPlayer(other, 45.0)).thenThrow(IllegalStateException("Disconnected after deposit"))

        assertTrue(auctions.cancelPlayerBid(other, id))
        verify(lang).sendErrorMessage(other, "auction.refund_uncertain")
        assertFalse(auctions.cancelPlayerBid(other, id))
        verify(fallback).depositPlayer(other, 45.0)
        transaction {
            assertTrue(Bids.selectAll().empty())
            assertEquals(20L, AuctionItems.selectAll().single()[AuctionItems.currentPrice])
            val held = AuctionCredits.selectAll().single()
            assertTrue(held[AuctionCredits.processing])
            assertEquals(45L, held[AuctionCredits.amount])
            assertEquals("vault:Fallback", held[AuctionCredits.provider])
            assertEquals(other.uniqueId.toString(), held[AuctionCredits.recipient])
        }
        assertNull(assertNotNull(settleExpired(id, deadline, "vault:Fallback") { true }).buyer)
        payCredits("vault:Fallback", deposit = { _, _ -> fail("Repeated an uncertain refund") }, warn = { fail(it) })
    }

    @Test
    fun aProviderCallbackSeesACommittedReservationAndCannotCancelOrBuyTheSameBid() {
        val auctions = placeVaultBid()
        `when`(fallback.depositPlayer(other, 45.0)).thenAnswer {
            assertNull(TransactionManager.currentOrNull())
            transaction {
                assertEquals(other.uniqueId.toString(), AuctionItems.selectAll().single()[AuctionItems.refundBidder])
            }
            assertFalse(auctions.cancelPlayerBid(other, id))
            assertFalse(auctions.placeBid(player, id, 100))
            assertFailsWith<IllegalStateException> { settleExpired(id, deadline, "vault:Fallback") { true } }
            true
        }
        assertTrue(auctions.cancelPlayerBid(other, id))
        verify(fallback).depositPlayer(other, 45.0)
        transaction {
            assertTrue(Bids.selectAll().empty())
            assertNull(AuctionItems.selectAll().single()[AuctionItems.refundBidder])
        }
    }

    @Test
    fun anInternalCancellationCannotAnnounceARefundThatCouldStillRollBack() {
        val auctions = manager(original)
        transaction {
            assertFalse(auctions.cancelPlayerBid(player, this@BidProviderTest.id))
            assertEquals(25L, Bids.selectAll().single()[Bids.bidAmount])
            rollback()
        }
        assertEquals(975.0, original.getBalance(player))
        assertTrue(auctions.cancelPlayerBid(player, id))
        assertEquals(1000.0, original.getBalance(player))
    }

    @Test
    fun aNestedBuyoutOrRaiseCannotContactTheExternalEconomy() {
        val auctions = placeVaultBid()
        transaction {
            assertFalse(auctions.placeBid(other, this@BidProviderTest.id, 100))
            assertFalse(auctions.placeBid(other, this@BidProviderTest.id, 50))
            assertEquals(45L, Bids.selectAll().single()[Bids.bidAmount])
        }
        verify(fallback, never()).has(other, 55.0)
        verify(fallback, never()).has(other, 5.0)
    }

    @Test
    fun nestedCancellationCannotDepositBeforeTheOuterTransactionCommits() {
        val auctions = placeVaultBid()
        transaction { assertFalse(auctions.cancelPlayerBid(other, this@BidProviderTest.id)) }
        verify(fallback, never()).depositPlayer(other, 45.0)
        transaction { assertEquals(45L, Bids.selectAll().single()[Bids.bidAmount]) }
    }

    @Test
    fun startupMovesAnInterruptedRefundToReviewOnceEvenAfterTheDeadline() {
        placeVaultBid()
        transaction {
            val listing = AuctionItems.selectAll().single()
            assertEquals(45L, reserveRefund(listing, other.uniqueId.toString(), "vault:Fallback"))
            AuctionItems.update { it[expiresAt] = LocalDateTime.now().minusHours(1) }
        }

        val reopened = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
        TransactionManager.defaultDatabase = reopened
        try {
            assertEquals(listOf(id), recoverInterruptedRefunds())
            assertTrue(recoverInterruptedRefunds().isEmpty())
            assertNull(assertNotNull(settleExpired(id, deadline, "internal") { true }).buyer)
            transaction {
                assertTrue(Bids.selectAll().empty())
                val held = AuctionCredits.selectAll().single()
                assertTrue(held[AuctionCredits.processing])
                assertEquals("vault:Fallback", held[AuctionCredits.provider])
                assertEquals(seller.toString(), MailBox.selectAll().single()[MailBox.playerUuid])
            }
        } finally {
            TransactionManager.closeAndUnregister(reopened)
            TransactionManager.defaultDatabase = db
        }
    }

    @Test
    fun aFailureSavingAConfirmedDepositCannotReopenTheBidForRefund() {
        val auctions = placeVaultBid()
        `when`(fallback.depositPlayer(other, 45.0)).thenReturn(true)
        transaction {
            exec("CREATE TRIGGER fail_cancel BEFORE DELETE ON bids BEGIN SELECT RAISE(ABORT, 'failure'); END")
        }
        assertFalse(auctions.cancelPlayerBid(other, id))
        transaction { exec("DROP TRIGGER fail_cancel") }
        assertFalse(auctions.cancelPlayerBid(other, id))
        assertEquals(listOf(id), recoverInterruptedRefunds())
        assertFalse(auctions.cancelPlayerBid(other, id))
        verify(fallback).depositPlayer(other, 45.0)
        transaction { assertTrue(AuctionCredits.selectAll().single()[AuctionCredits.processing]) }
    }

    @Test
    fun anExplicitRejectionKeepsTheBidAndAllowsAnotherAttempt() {
        val auctions = placeVaultBid()
        `when`(fallback.depositPlayer(other, 45.0)).thenReturn(false, true)
        assertFalse(auctions.cancelPlayerBid(other, id))
        transaction {
            assertEquals(45L, Bids.selectAll().single()[Bids.bidAmount])
            assertEquals(45L, AuctionItems.selectAll().single()[AuctionItems.currentPrice])
        }
        assertTrue(auctions.cancelPlayerBid(other, id))
        transaction {
            assertTrue(Bids.selectAll().empty())
            assertTrue(AuctionCredits.selectAll().empty())
        }
    }

    @Test
    fun expiryPaysTheSellerAndLosingBidderOnlyWhenTheOriginalProviderReturns() {
        assertTrue(manager(original).placeBid(other, id, 40))
        assertEquals(other.uniqueId, settleExpired(id, deadline, "vault:Fallback") { true }?.buyer?.uuid)
        val paid = mutableListOf<Pair<UUID, Long>>()
        fun pay(provider: String) = payCredits(provider, internalEconomy = provider == "internal",
            deposit = { recipient, amount -> paid.add(recipient to amount) }, warn = {})
        pay("vault:Fallback")
        pay("vault:Another")
        assertTrue(paid.isEmpty())
        repeat(2) { pay("internal") }
        assertEquals(listOf(seller to 40L, player.uniqueId to 25L), paid)
        transaction {
            assertEquals(other.uniqueId.toString(), MailBox.selectAll().single()[MailBox.playerUuid])
            assertTrue(AuctionCredits.selectAll().empty())
        }
    }
}
