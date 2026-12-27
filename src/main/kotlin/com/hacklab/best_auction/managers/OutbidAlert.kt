package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.select
import java.util.UUID

internal fun previousLeader(auction: Int, price: Long, challenger: UUID): UUID? {
    val owner = Bids.slice(Bids.bidderUuid).select {
        (Bids.auctionItem eq auction) and (Bids.bidAmount eq price)
    }.orderBy(Bids.id, SortOrder.DESC).limit(1).singleOrNull()?.get(Bids.bidderUuid) ?: return null
    return runCatching { UUID.fromString(owner) }.getOrNull()?.takeUnless { it == challenger }
}
