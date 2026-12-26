package com.hacklab.best_auction.managers

import com.hacklab.best_auction.data.BidSyncData
import com.hacklab.best_auction.database.AuctionItems
import com.hacklab.best_auction.database.Bids
import org.jetbrains.exposed.sql.*
import java.time.format.DateTimeFormatter

/** Read in the auction snapshot transaction without duplicating serialized items in the join. */
internal fun Transaction.activeSyncBids(enabled: Boolean): Map<Int, List<BidSyncData>> {
    if (!enabled) return emptyMap()
    return (Bids innerJoin AuctionItems)
        .slice(Bids.auctionItem, Bids.bidderUuid, Bids.bidderName, Bids.bidAmount, Bids.createdAt)
        .select { AuctionItems.isActive and not(AuctionItems.isSold) }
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
