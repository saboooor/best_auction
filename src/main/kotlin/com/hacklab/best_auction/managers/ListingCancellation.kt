package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import com.hacklab.best_auction.database.MailBox
import org.jetbrains.exposed.sql.*
import java.time.LocalDateTime
import java.util.UUID

internal enum class Cancellation { UNAVAILABLE, HAS_BIDS, RETURNED }

/** The listing lookup, eligibility check and mailbox transfer share one transaction. */
internal fun Transaction.returnListing(
    row: ResultRow?, seller: UUID, canRestore: (ResultRow) -> Boolean
): Cancellation {
    if (row == null || row[AuctionItems.sellerUuid] != seller.toString()) return Cancellation.UNAVAILABLE
    val id = row[AuctionItems.id]
    if (!Bids.select { Bids.auctionItem eq id }.empty()) return Cancellation.HAS_BIDS
    val data = row[AuctionItems.itemData]
    check(canRestore(row)) { "Could not restore item for auction $id" }
    val changed = AuctionItems.update({
        (AuctionItems.id eq id) and AuctionItems.isActive and not(AuctionItems.isSold)
    }) { it[isActive] = false }
    if (changed != 1) return Cancellation.UNAVAILABLE
    MailBox.insert {
        it[playerUuid] = seller.toString()
        it[playerName] = row[AuctionItems.sellerName]
        it[itemData] = data
        it[reason] = "Auction cancelled - item returned"
        it[createdAt] = LocalDateTime.now()
    }
    return Cancellation.RETURNED
}
