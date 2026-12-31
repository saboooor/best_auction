package com.hacklab.best_auction.managers

import com.hacklab.best_auction.data.BidSyncData
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Both queries use the same deadline, even if an auction expires while reading the bids. */
internal fun Transaction.activeSyncAuctions(
    includeBids: Boolean, at: LocalDateTime = LocalDateTime.now()
): List<Pair<ResultRow, List<BidSyncData>>> {
    val bids = activeSyncBids(includeBids, at)
    return AuctionItems.select { openAuction(at) }
        .orderBy(AuctionItems.createdAt to SortOrder.ASC, AuctionItems.id to SortOrder.ASC)
        .map { it to bids[it[AuctionItems.id].value].orEmpty() }
}

/** Read in the auction snapshot transaction without duplicating serialized items in the join. */
internal fun Transaction.activeSyncBids(enabled: Boolean, at: LocalDateTime): Map<Int, List<BidSyncData>> {
    if (!enabled) return emptyMap()
    return (Bids innerJoin AuctionItems)
        .slice(Bids.auctionItem, Bids.bidderUuid, Bids.bidderName, Bids.bidAmount, Bids.createdAt)
        .select { openAuction(at) }
        .orderBy(Bids.auctionItem to SortOrder.ASC, Bids.createdAt to SortOrder.ASC, Bids.id to SortOrder.ASC)
        .groupBy({ it[Bids.auctionItem].value }) { row ->
            BidSyncData(
                bidderUuid = row[Bids.bidderUuid],
                bidderName = row[Bids.bidderName],
                bidAmount = row[Bids.bidAmount],
                createdAt = row[Bids.createdAt].format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            )
        }
}
