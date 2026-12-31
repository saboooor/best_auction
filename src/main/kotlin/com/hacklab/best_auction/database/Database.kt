package com.hacklab.best_auction.database

import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.transaction
import java.io.File

class DatabaseManager(private val dataFolder: File) {
    
    fun init() {
        if (!dataFolder.exists()) {
            dataFolder.mkdirs()
        }
        
        val dbFile = File(dataFolder, "auction.db")
        Database.connect("jdbc:sqlite:${dbFile.absolutePath}", "org.sqlite.JDBC")
        
        transaction {
            SchemaUtils.create(AuctionItems, Bids, MailBox, AuctionSettings, PlayerLanguageSettings, CloudSyncStatus, PlayerBalances)
            ensureSettlementColumns()
        }
        transaction { ensureMarketplaceIndexes() }
    }
}

internal fun Transaction.ensureSettlementColumns() {
    SchemaUtils.createMissingTablesAndColumns(AuctionItems, AuctionCredits)
}

// SchemaUtils.create only provisions new tables. Existing servers need the same indexes.
internal fun Transaction.ensureMarketplaceIndexes() {
    exec("CREATE INDEX IF NOT EXISTS bids_by_player ON bids (bidder_uuid, auction_item_id, created_at DESC)")
    exec("CREATE INDEX IF NOT EXISTS bids_by_auction ON bids (auction_item_id, bid_amount DESC, created_at DESC)")
    exec("CREATE INDEX IF NOT EXISTS mail_by_player ON mailbox (player_uuid, is_collected)")
    exec("CREATE INDEX IF NOT EXISTS listings_by_seller ON auction_items (seller_uuid, created_at DESC)")
    exec("CREATE INDEX IF NOT EXISTS listings_by_expiry ON auction_items (expires_at, is_active, is_sold)")
}
