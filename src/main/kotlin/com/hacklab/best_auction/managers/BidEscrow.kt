package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import java.time.LocalDateTime

internal fun latestBidAmount(id: Int, bidder: String): Long? =
    Bids.slice(Bids.bidAmount).select { (Bids.auctionItem eq id) and (Bids.bidderUuid eq bidder) }
        .orderBy(Bids.createdAt to SortOrder.DESC, Bids.id to SortOrder.DESC)
        .limit(1).singleOrNull()?.get(Bids.bidAmount)

/** The old bid has already been withdrawn. Only the increase needs funding. */
internal fun Transaction.replaceBid(
    id: Int, bidder: String, name: String, amount: Long, provider: String,
    restore: ((Long) -> Unit)? = null, withdraw: (Long) -> Boolean
): Boolean {
    repetitionAttempts = 1 // An external withdrawal cannot safely be replayed.
    val previous = latestBidAmount(id, bidder) ?: 0L
    if (amount <= previous) return false

    Bids.deleteWhere { (auctionItem eq id) and (bidderUuid eq bidder) }
    Bids.insert {
        it[auctionItem] = id
        it[bidderUuid] = bidder
        it[bidderName] = name
        it[bidAmount] = amount
        it[createdAt] = LocalDateTime.now()
    }
    check(AuctionItems.update({
        (AuctionItems.id eq id) and AuctionItems.refundBidder.isNull() and
            (AuctionItems.bidProvider.isNull() or (AuctionItems.bidProvider eq provider))
    }) {
        it[currentPrice] = amount
        it[bidProvider] = provider
    } == 1) { "Cannot mix economies on auction $id" }

    val difference = amount - previous
    if (!withdraw(difference)) {
        rollback()
        return false
    }
    if (restore != null) onBidOutcome(onRollback = { restore(difference) })
    return true
}

internal fun Transaction.removeBid(auction: ResultRow, bidder: String): Long? {
    val id = auction[AuctionItems.id].value
    val amount = latestBidAmount(id, bidder) ?: return null
    Bids.deleteWhere { (auctionItem eq id) and (bidderUuid eq bidder) }
    if (amount == auction[AuctionItems.currentPrice]) {
        val next = Bids.select { Bids.auctionItem eq id }.orderBy(Bids.bidAmount to SortOrder.DESC)
            .limit(1).singleOrNull()?.get(Bids.bidAmount)
        AuctionItems.update({ AuctionItems.id eq id }) {
            it[currentPrice] = next ?: auction[AuctionItems.startPrice]
            if (next == null) it[bidProvider] = null
        }
    }
    return amount
}

internal fun Transaction.refundBid(
    auction: ResultRow, bidder: String, restore: ((Long) -> Unit)? = null, refund: (Long) -> Boolean
): Long? {
    repetitionAttempts = 1
    val amount = removeBid(auction, bidder) ?: return null
    check(refund(amount)) { "Economy rejected bid refund for auction ${auction[AuctionItems.id]}" }
    if (restore != null) onBidOutcome(onRollback = { restore(amount) })
    return amount
}
