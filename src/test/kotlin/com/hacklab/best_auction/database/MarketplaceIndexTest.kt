package com.hacklab.best_auction.database

import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.*

class MarketplaceIndexTest {
    private val file = Files.createTempFile("indexes", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    @Test
    fun existingDatabaseGetsIndexedWithoutRewritingMail() {
        transaction(db) {
            SchemaUtils.create(AuctionItems, Bids, MailBox)
            MailBox.insert {
                it[playerUuid] = "seller"
                it[playerName] = "Seller"
                it[itemData] = "data"
                it[reason] = "Purchase"
            }
            repeat(2) { ensureMarketplaceIndexes() }
            assertEquals("data", MailBox.selectAll().single()[MailBox.itemData])

            fun uses(index: String, query: Query) {
                val sql = query.prepareSQL(this, prepared = false)
                val plan = exec("EXPLAIN QUERY PLAN $sql", explicitStatementType =
                    org.jetbrains.exposed.sql.statements.StatementType.SELECT) { result ->
                    buildList { while (result.next()) add(result.getString("detail")) }
                }.orEmpty()
                assertTrue(plan.any { "SEARCH" in it && index in it }, "$sql used $plan")
            }
            uses("bids_by_player", Bids.select {
                (Bids.bidderUuid eq "player") and (Bids.auctionItem eq 1)
            }.orderBy(Bids.createdAt, SortOrder.DESC))
            uses("bids_by_auction", Bids.select { Bids.auctionItem eq 1 }
                .orderBy(Bids.bidAmount, SortOrder.DESC))
            uses("mail_by_player", MailBox.select { (MailBox.playerUuid eq "seller") and not(MailBox.isCollected) })
            uses("listings_by_seller", AuctionItems.select {
                (AuctionItems.sellerUuid eq "seller") and AuctionItems.isActive and not(AuctionItems.isSold)
            })
            uses("listings_by_expiry", AuctionItems.slice(AuctionItems.id).select {
                AuctionItems.isActive and not(AuctionItems.isSold) and
                    (AuctionItems.expiresAt lessEq LocalDateTime.now())
            })
            uses("listings_by_expiry", AuctionItems.select {
                (AuctionItems.isActive eq true) and (AuctionItems.isSold eq false) and
                    (AuctionItems.expiresAt less LocalDateTime.now())
            })
        }
    }
}
