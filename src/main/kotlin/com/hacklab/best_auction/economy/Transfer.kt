package com.hacklab.best_auction.economy

import org.bukkit.entity.Player
import org.jetbrains.exposed.sql.transactions.TransactionManager

internal fun EconomyProvider.transfer(from: Player, to: Player, amount: Long): Boolean {
    if (amount <= 0 || from.uniqueId == to.uniqueId) return false
    // A failed internal transfer rolls back its transaction. An external
    // payment cannot be undone by a caller's rollback.
    if (TransactionManager.isInitialized() && TransactionManager.currentOrNull() != null) return false
    if (this is InternalEconomy) return transferBalance(from, to, amount)

    val value = amount.toDouble()
    if (value >= Long.MAX_VALUE.toDouble() || value.toLong() != amount) return false
    if (!withdrawPlayer(from, value)) return false
    if (depositPlayer(to, value)) return true

    // Only compensate an explicit rejection. A provider exception may mean the
    // deposit succeeded but the response was lost, so the caller logs it for review.
    check(depositPlayer(from, value)) { "Recipient deposit and sender refund both failed" }
    return false
}
