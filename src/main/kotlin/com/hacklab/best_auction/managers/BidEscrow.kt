package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import java.time.LocalDateTime

/** The old bid has already been withdrawn. Only the increase needs funding. */
internal fun Transaction.replaceBid(
    id: Int, bidder: String, name: String, amount: Long,
    restore: ((Long) -> Unit)? = null, withdraw: (Long) -> Boolean
): Boolean {
    repetitionAttempts = 1 // An external withdrawal cannot safely be replayed.
    val previous = Bids.select { (Bids.auctionItem eq id) and (Bids.bidderUuid eq bidder) }
        .orderBy(Bids.createdAt to SortOrder.DESC, Bids.id to SortOrder.DESC)
        .limit(1).singleOrNull()?.get(Bids.bidAmount) ?: 0L
    if (amount <= previous) return false

    Bids.deleteWhere { (auctionItem eq id) and (bidderUuid eq bidder) }
    Bids.insert {
        it[auctionItem] = id
        it[bidderUuid] = bidder
        it[bidderName] = name
        it[bidAmount] = amount
        it[createdAt] = LocalDateTime.now()
    }
    AuctionItems.update({ AuctionItems.id eq id }) { it[currentPrice] = amount }

    val difference = amount - previous
    if (!withdraw(difference)) {
        rollback()
        return false
    }
    if (restore != null) onBidOutcome(onRollback = { restore(difference) })
    return true
}

internal fun Transaction.refundBid(
    auction: ResultRow, bidder: String, restore: ((Long) -> Unit)? = null, refund: (Long) -> Boolean
): Long? {
    repetitionAttempts = 1
    val id = auction[AuctionItems.id].value
    val bid = Bids.select { (Bids.auctionItem eq id) and (Bids.bidderUuid eq bidder) }
        .orderBy(Bids.createdAt to SortOrder.DESC, Bids.id to SortOrder.DESC)
        .limit(1).singleOrNull() ?: return null
    val amount = bid[Bids.bidAmount]
    Bids.deleteWhere { (auctionItem eq id) and (bidderUuid eq bidder) }
    if (amount == auction[AuctionItems.currentPrice]) {
        val next = Bids.select { Bids.auctionItem eq id }.orderBy(Bids.bidAmount to SortOrder.DESC)
            .limit(1).singleOrNull()?.get(Bids.bidAmount) ?: auction[AuctionItems.startPrice]
        AuctionItems.update({ AuctionItems.id eq id }) { it[currentPrice] = next }
    }
    check(refund(amount)) { "Economy rejected bid refund for auction $id" }
    if (restore != null) onBidOutcome(onRollback = { restore(amount) })
    return amount
}
