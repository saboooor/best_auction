package com.hacklab.best_auction.managers

import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction

/**
 * Listing and collection move items between SQLite and a live inventory.
 * Exposed normally shares a caller's transaction. A reentrant command could
 * then move a stack before the caller rolls back, or roll back the caller's bid.
 */
internal fun <T> inventoryTransaction(block: Transaction.() -> T): T {
    check(TransactionManager.currentOrNull() == null) {
        "Cannot transfer auction items during another transaction"
    }
    return transaction {
        repetitionAttempts = 1 // Never replay an inventory change or a listing fee.
        block()
    }
}
