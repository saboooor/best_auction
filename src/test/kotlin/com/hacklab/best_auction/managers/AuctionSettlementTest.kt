package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.*

class AuctionSettlementTest {
    private val file = Files.createTempFile("auctions", ".db")
    private val database = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val now = LocalDateTime.of(2026, 1, 2, 3, 4)
    private val seller = UUID.randomUUID()
    private val winner = UUID.randomUUID()
    private val loser = UUID.randomUUID()

    @BeforeTest
    fun setUp() {
        TransactionManager.defaultDatabase = database
        transaction { SchemaUtils.create(AuctionItems, Bids, MailBox, AuctionCredits) }
    }

    @AfterTest
    fun tearDown() {
        TransactionManager.closeAndUnregister(database)
        Files.delete(file)
    }

    private fun listing(expires: LocalDateTime = now) = transaction {
        AuctionItems.insertAndGetId {
            it[sellerUuid] = seller.toString()
            it[sellerName] = "Seller"
            it[itemData] = "original bytes"
            it[startPrice] = 10
            it[currentPrice] = 10
            it[listingFee] = 0
            it[category] = "FOOD"
            it[expiresAt] = expires
        }.value
    }

    private fun bid(id: Int, player: UUID, amount: Long) = transaction {
        Bids.insert {
            it[auctionItem] = id
            it[bidderUuid] = player.toString()
            it[bidderName] = "Bidder"
            it[bidAmount] = amount
        }
    }

    @Test
    fun highestBidWinsOnceAndOnlyLosingBidsAreRefunded() {
        val id = listing()
        bid(id, winner, 60)
        bid(id, loser, 25)
        assertEquals(winner, settleExpired(id, now, "vault:A") { true }?.buyer?.uuid)
        assertNull(settleExpired(id, now, "vault:A") { true })
        transaction {
            assertEquals(0L, Bids.selectAll().count())
            val mail = MailBox.selectAll().single()
            assertEquals(winner.toString(), mail[MailBox.playerUuid])
            assertEquals("original bytes", mail[MailBox.itemData])
            val row = AuctionItems.selectAll().single()
            assertTrue(row[AuctionItems.isSold])
            assertEquals(60L, row[AuctionItems.currentPrice])
        }
        val paid = mutableListOf<Pair<UUID, Long>>()
        repeat(2) { payCredits("vault:A", deposit = { uuid, amount -> paid.add(uuid to amount) }, warn = { fail(it) }) }
        assertEquals(listOf(seller to 60L, loser to 25L), paid)
    }

    @Test
    fun unsoldItemReturnsOnlyAtTheDeadline() {
        val id = listing()
        listing(now.plusMinutes(1))
        assertNull(settleExpired(id, now.minusSeconds(1), "vault:A") { true })
        assertEquals(listOf(id), expiredAuctionIds(now))
        assertNull(assertNotNull(settleExpired(id, now, "vault:A") { true }).buyer)
        assertTrue(expiredAuctionIds(now).isEmpty())
        transaction {
            assertEquals(seller.toString(), MailBox.selectAll().single()[MailBox.playerUuid])
            assertEquals(0L, AuctionCredits.selectAll().count())
        }
    }

    @Test
    fun unreadableItemDoesNotConsumeBids() {
        val id = listing()
        bid(id, winner, 60)
        assertFailsWith<IllegalStateException> { settleExpired(id, now, "vault:A") { false } }
        assertEquals(listOf(id), expiredAuctionIds(now))
        transaction {
            assertEquals(1L, Bids.selectAll().count())
            assertEquals(0L, MailBox.selectAll().count())
        }
    }

    @Test
    fun rejectedRefundRetriesWithoutRepeatingSuccessfulPayment() {
        val id = listing()
        bid(id, winner, 60)
        bid(id, loser, 25)
        transaction { settleAuction(AuctionItems.selectAll().single(), "vault:A", Purchase(winner, "Buyer", 80)) }
        val paid = mutableListOf<Pair<UUID, Long>>()
        payCredits("vault:A", id, deposit = { uuid, amount -> uuid != loser && paid.add(uuid to amount) }, warn = {})
        assertEquals(listOf(seller to 80L), paid)
        payCredits("vault:A", deposit = { uuid, amount -> paid.add(uuid to amount) }, warn = { fail(it) })
        assertEquals(listOf(seller to 80L, loser to 25L), paid)
    }

    @Test
    fun ambiguousDepositIsHeldForReview() {
        val id = listing()
        bid(id, winner, 60)
        settleExpired(id, now, "vault:A") { true }
        var warned = false
        payCredits("vault:A", deposit = { _, _ -> error("Provider disconnected") }, warn = { warned = true })
        assertTrue(warned)
        payCredits("vault:A", deposit = { _, _ -> fail("Attempted double payment") }, warn = { fail(it) })
        transaction { assertTrue(AuctionCredits.selectAll().single()[AuctionCredits.processing]) }
    }

    @Test
    fun rejectedInternalPaymentRollsBackTheCreditRemoval() {
        val id = listing()
        bid(id, winner, 60)
        settleExpired(id, now, "internal") { true }
        payCredits("internal", internalEconomy = true, deposit = { _, _ -> false }, warn = {})
        transaction { assertEquals(1L, AuctionCredits.selectAll().count()) }
        payCredits("internal", internalEconomy = true, deposit = { uuid, amount ->
            uuid == seller && amount == 60L
        }, warn = { fail(it) })
        transaction { assertEquals(0L, AuctionCredits.selectAll().count()) }
    }

    @Test
    fun upgradeKeepsExistingBidsAndLeavesTheirUnknownProviderUnset() {
        val id = listing()
        bid(id, winner, 60)
        transaction {
            exec("ALTER TABLE auction_items DROP COLUMN bid_provider")
            exec("ALTER TABLE auction_items DROP COLUMN refund_bidder")
        }
        repeat(2) { transaction { ensureSettlementColumns() } }
        transaction {
            assertNull(AuctionItems.selectAll().single()[AuctionItems.bidProvider])
            assertEquals(60L, Bids.selectAll().single()[Bids.bidAmount])
        }

        // Pre-upgrade auctions keep the documented requirement to use the original economy.
        assertEquals(winner, settleExpired(id, now, "vault:A") { true }?.buyer?.uuid)
        transaction { assertEquals("vault:A", AuctionCredits.selectAll().single()[AuctionCredits.provider]) }
    }

    @Test
    fun existingCreditsWithoutAProviderStayPendingAfterUpgrade() {
        transaction {
            exec("ALTER TABLE auction_credits DROP COLUMN provider")
            exec("INSERT INTO auction_credits (auction_id, recipient, amount, processing) VALUES (1, '$seller', 60, 0)")
        }
        transaction { ensureSettlementColumns() }
        payCredits("internal", internalEconomy = true, deposit = { _, _ -> fail("Unknown provider") }, warn = {})
        transaction { assertNull(AuctionCredits.selectAll().single()[AuctionCredits.provider]) }
    }

    @Test
    fun aProviderChangeCannotRedirectOrDiscardAPendingPayment() {
        val id = listing()
        bid(id, winner, 60)
        settleExpired(id, now, "vault:A") { true }
        for (current in listOf("internal", "vault:B")) {
            val warnings = mutableListOf<String>()
            payCredits(current, internalEconomy = current == "internal",
                deposit = { _, _ -> fail("Wrong provider") }, warn = { warnings.add(it) })
            assertContains(warnings.single(), "vault:A")
        }
        val paid = mutableListOf<Pair<UUID, Long>>()
        payCredits("vault:A", deposit = { uuid, amount -> paid.add(uuid to amount) }, warn = { fail(it) })
        assertEquals(listOf(seller to 60L), paid)
        transaction { assertTrue(AuctionCredits.selectAll().empty()) }
    }

    @Test
    fun failedBuyoutRollsBackMailCreditsAndBidRemoval() {
        val id = listing(now.plusHours(1))
        bid(id, loser, 25)
        transaction {
            settleAuction(AuctionItems.selectAll().single(), "vault:A", Purchase(winner, "Buyer", 80))
            rollback()
        }
        transaction {
            assertTrue(AuctionItems.selectAll().single()[AuctionItems.isActive])
            assertEquals(1L, Bids.selectAll().count())
            assertEquals(0L, MailBox.selectAll().count())
            assertEquals(0L, AuctionCredits.selectAll().count())
        }
    }
}
