package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.MailBox
import org.jetbrains.exposed.sql.*
import java.util.UUID

internal data class MailPage<T>(val items: List<T>, val current: Int, val last: Int, val unreadable: Int)

internal fun Transaction.unclaimedMail(owner: UUID): Query =
    MailBox.select { (MailBox.playerUuid eq owner.toString()) and not(MailBox.isCollected) }

internal fun <T : Any> Transaction.mailPage(
    owner: UUID, requested: Int, size: Int, decode: (ResultRow) -> T?
): MailPage<T> {
    require(size > 0)
    val query = unclaimedMail(owner)
    val last = ((query.count() - 1).coerceAtLeast(0) / size).toInt()
    val current = requested.coerceIn(0, last)
    val rows = query.orderBy(MailBox.id, SortOrder.ASC).limit(size, current.toLong() * size).toList()
    val items = rows.mapNotNull(decode)
    return MailPage(items, current, last, rows.size - items.size)
}
