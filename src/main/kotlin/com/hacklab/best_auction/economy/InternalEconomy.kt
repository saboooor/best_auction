package com.hacklab.best_auction.economy

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.PlayerBalances
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.plus
import org.jetbrains.exposed.sql.transactions.transaction
import java.text.NumberFormat
import java.time.LocalDateTime
import java.util.*

/**
 * Internal economy system
 * Stores and manages balances in SQLite
 */
class InternalEconomy(private val plugin: Main) : EconomyProvider {

    override val name: String = "BestAuction Internal Economy"

    private val currencyName: String
        get() = plugin.config.getString("currency.fallback_currency", "gil") ?: "gil"

    private val startingBalance: Long
        get() = plugin.config.getLong("economy.internal.starting_balance", 1000)

    override fun currencyNamePlural(): String = currencyName

    override fun format(amount: Double): String {
        val formatter = NumberFormat.getNumberInstance(Locale.getDefault())
        return "${formatter.format(amount.toLong())} $currencyName"
    }

    override fun has(player: Player, amount: Double): Boolean {
        return validAmount(amount) && getBalance(player) >= amount
    }

    override fun has(player: OfflinePlayer, amount: Double): Boolean {
        return validAmount(amount) && getBalance(player) >= amount
    }

    override fun hasAccount(player: Player): Boolean {
        return transaction {
            PlayerBalances.select { PlayerBalances.playerUuid eq player.uniqueId.toString() }.count() > 0
        }
    }

    override fun hasAccount(player: OfflinePlayer): Boolean {
        return transaction {
            PlayerBalances.select { PlayerBalances.playerUuid eq player.uniqueId.toString() }.count() > 0
        }
    }

    override fun withdrawPlayer(player: Player, amount: Double): Boolean {
        return withdrawPlayer(player as OfflinePlayer, amount)
    }

    override fun withdrawPlayer(player: OfflinePlayer, amount: Double): Boolean {
        if (!validAmount(amount)) return false
        return adjust(player, -amount.toLong())
    }

    override fun depositPlayer(player: Player, amount: Double): Boolean {
        return depositPlayer(player as OfflinePlayer, amount)
    }

    override fun depositPlayer(player: OfflinePlayer, amount: Double): Boolean {
        if (!validAmount(amount)) return false
        return adjust(player, amount.toLong())
    }

    private fun validAmount(amount: Double) =
        amount >= 0 && amount < Long.MAX_VALUE.toDouble() && amount % 1.0 == 0.0

    private fun adjust(player: OfflinePlayer, delta: Long): Boolean = transaction {
        ensureAccount(player)
        PlayerBalances.update({
            val safe = if (delta < 0) PlayerBalances.balance greaterEq -delta
                else PlayerBalances.balance lessEq (Long.MAX_VALUE - delta)
            (PlayerBalances.playerUuid eq player.uniqueId.toString()) and safe
        }) {
            it[balance] = balance + delta
            it[updatedAt] = LocalDateTime.now()
        } == 1
    }

    internal fun transferBalance(from: Player, to: Player, amount: Long): Boolean = transaction {
        if (!adjust(from, -amount) || !adjust(to, amount)) {
            rollback()
            return@transaction false
        }
        true
    }

    override fun getBalance(player: Player): Double {
        return getBalance(player as OfflinePlayer)
    }

    override fun getBalance(player: OfflinePlayer): Double {
        val uuid = player.uniqueId.toString()

        return transaction {
            ensureAccount(player)

            PlayerBalances.select { PlayerBalances.playerUuid eq uuid }
                .map { it[PlayerBalances.balance].toDouble() }
                .firstOrNull() ?: startingBalance.toDouble()
        }
    }

    /**
     * Set a player's balance (for administrators)
     */
    fun setBalance(player: OfflinePlayer, amount: Long): Boolean {
        if (amount < 0) return false
        val uuid = player.uniqueId.toString()

        return transaction {
            ensureAccount(player)

            PlayerBalances.update({ PlayerBalances.playerUuid eq uuid }) {
                it[balance] = amount
                it[updatedAt] = LocalDateTime.now()
            }
            true
        }
    }

    /**
     * Create an account if it does not exist
     */
    private fun ensureAccount(player: OfflinePlayer) {
        val uuid = player.uniqueId.toString()
        val playerName = player.name ?: "Unknown"

        val exists = PlayerBalances.select { PlayerBalances.playerUuid eq uuid }.count() > 0

        if (!exists) {
            PlayerBalances.insert {
                it[playerUuid] = uuid
                it[PlayerBalances.playerName] = playerName
                it[balance] = startingBalance
                it[updatedAt] = LocalDateTime.now()
            }
            plugin.logger.info("Created internal economy account for $playerName with starting balance: $startingBalance")
        }
    }
}
