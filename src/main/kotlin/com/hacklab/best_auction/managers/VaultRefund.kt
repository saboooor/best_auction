package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionCredits
import com.hacklab.best_auction.database.AuctionItems
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.transaction

internal enum class RefundOutcome { PAID, REJECTED, UNKNOWN }

/** Reserve the bid in SQLite before calling Vault. Never replay an external deposit. */
internal fun Transaction.reserveRefund(auction: ResultRow, bidder: String, provider: String): Long? {
    val id = auction[AuctionItems.id].value
    val amount = latestBidAmount(id, bidder) ?: return null
    check(AuctionItems.update({
        (AuctionItems.id eq id) and AuctionItems.refundBidder.isNull() and
            (AuctionItems.bidProvider.isNull() or (AuctionItems.bidProvider eq provider))
    }) {
        it[bidProvider] = provider
        it[refundBidder] = bidder
    } == 1) { "Could not reserve refund for auction $id" }
    return amount
}

/** A rejection leaves the bid in place. A lost acknowledgement needs the same review as a sale credit. */
internal fun Transaction.finishRefund(id: Int, bidder: String, outcome: RefundOutcome) {
    val auction = AuctionItems.select {
        (AuctionItems.id eq id) and (AuctionItems.refundBidder eq bidder)
    }.single()
    if (outcome != RefundOutcome.REJECTED) {
        val amount = checkNotNull(removeBid(auction, bidder))
        if (outcome == RefundOutcome.UNKNOWN) {
            AuctionCredits.insert {
                it[auctionId] = id
                it[recipient] = bidder
                it[provider] = auction[AuctionItems.bidProvider]
                it[AuctionCredits.amount] = amount
                it[processing] = true
            }
        }
    }
    AuctionItems.update({ AuctionItems.id eq id }) { it[refundBidder] = null }
}

/** Only run at startup, before the server can start any new refund calls. */
internal fun recoverInterruptedRefunds(): List<Int> = transaction {
    val pending = AuctionItems.slice(AuctionItems.id, AuctionItems.refundBidder)
        .select { AuctionItems.refundBidder.isNotNull() }.toList()
    pending.map {
        val id = it[AuctionItems.id].value
        finishRefund(id, checkNotNull(it[AuctionItems.refundBidder]), RefundOutcome.UNKNOWN)
        id
    }
}
