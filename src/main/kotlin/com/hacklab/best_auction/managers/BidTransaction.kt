package com.hacklab.best_auction.managers

import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.statements.StatementInterceptor

/** Exposed can commit again after an explicit rollback. Only the first outcome counts. */
internal fun Transaction.onBidOutcome(onRollback: () -> Unit = {}, onCommit: () -> Unit = {}) {
    registerInterceptor(object : StatementInterceptor {
        private var pending = true

        override fun afterRollback(transaction: Transaction) = complete(onRollback)
        override fun afterCommit(transaction: Transaction) = complete(onCommit)

        private fun complete(action: () -> Unit) {
            if (!pending) return
            pending = false
            action()
        }
    })
}
