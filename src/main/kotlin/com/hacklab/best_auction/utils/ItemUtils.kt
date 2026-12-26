package com.hacklab.best_auction.utils

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.io.BukkitObjectInputStream
import org.bukkit.util.io.BukkitObjectOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.*

object ItemUtils {
    
    fun serializeItemStack(item: ItemStack): String {
        return try {
            val outputStream = ByteArrayOutputStream()
            val dataOutput = BukkitObjectOutputStream(outputStream)
            dataOutput.writeObject(item)
            dataOutput.close()
            Base64.getEncoder().encodeToString(outputStream.toByteArray())
        } catch (e: Exception) {
            ""
        }
    }
    
    fun deserializeItemStack(data: String): ItemStack? {
        return try {
            val inputStream = ByteArrayInputStream(Base64.getDecoder().decode(data))
            val dataInput = BukkitObjectInputStream(inputStream)
            val item = dataInput.readObject() as ItemStack
            dataInput.close()
            item
        } catch (e: Exception) {
            null
        }
    }
    
    fun calculateFee(price: Long, isStack: Boolean): Long {
        val baseFee = if (isStack) (price * 0.005).toLong() + 4 else (price * 0.01).toLong() + 1
        return minOf(baseFee, 10000L)
    }
    
    fun removeItemName(item: ItemStack): ItemStack {
        val clone = item.clone()
        val meta = clone.itemMeta
        if (meta != null && meta.hasDisplayName()) {
            meta.setDisplayName(null)
            clone.itemMeta = meta
        }
        return clone
    }
    
    fun isValidForAuction(item: ItemStack, langManager: com.hacklab.best_auction.utils.LangManager? = null, player: org.bukkit.entity.Player? = null): Pair<Boolean, String> {
        if (item.type.isAir) {
            val message = if (langManager != null && player != null) {
                langManager.getMessage(player, "auction.cannot_auction_air")
            } else {
                "Cannot auction air!"
            }
            return false to message
        }
        
        // Note: Stack quantity validation is now handled in AuctionManager based on config
        
        val meta = item.itemMeta
        if (meta != null) {
            if (meta.hasEnchants() && item.durability > 0) {
                val message = if (langManager != null && player != null) {
                    langManager.getMessage(player, "auction.enchanted_items_full_durability")
                } else {
                    "Enchanted items must be at full durability!"
                }
                return false to message
            }
        }
        
        return true to ""
    }
    
    fun formatPrice(price: Long): String {
        val scale = when {
            price >= 1_000_000_000 -> 9
            price >= 1_000_000 -> 6
            price >= 1_000 -> 3
            else -> return price.toString()
        }
        // Never round a minimum bid or a buyout to a different amount.
        val compact = java.math.BigDecimal.valueOf(price, scale).stripTrailingZeros()
        if (compact.scale() > 2) return price.toString()
        val suffix = when (scale) {
            9 -> "B"
            6 -> "M"
            else -> "K"
        }
        return compact.toPlainString() + suffix
    }

    private val currencyAmount = Regex("""[0-9]+(?:[.,'’ \u00a0\u202f][0-9]+)*""")

    private fun compactCurrency(formatted: String, price: Long, amount: String): String? {
        val match = currencyAmount.find(formatted) ?: return null
        val whole = price.toString()
        val number = match.value
        if (number.filter(Char::isDigit) != whole) {
            // Providers can group thousands and append a zero fraction, e.g. $1,500.00.
            val decimal = number.lastIndexOfAny(charArrayOf('.', ','))
            if (decimal < 0 || number.substring(decimal + 1).any { it != '0' } ||
                number.take(decimal).filter(Char::isDigit) != whole) return null
        }
        return if (amount == whole) formatted else formatted.replaceRange(match.range, amount)
    }

    fun formatPriceWithCurrency(price: Long, economy: com.hacklab.best_auction.economy.EconomyProvider?, plugin: com.hacklab.best_auction.Main? = null): String {
        val amount = formatPrice(price)
        val config = plugin?.config
        val fallback = config?.getString("currency.fallback_currency")?.takeIf { it.isNotBlank() } ?: "gil"
        val symbol = config?.getString("currency.currency_symbol").orEmpty()
        return try {
            if (economy != null && config?.getBoolean("currency.use_vault_format", true) != false) {
                compactCurrency(economy.format(price.toDouble()), price, amount)?.let { return it }
            }
            if (symbol.isNotBlank()) return "$symbol$amount"
            val currency = economy?.currencyNamePlural()?.takeIf { it.isNotBlank() } ?: fallback
            "$amount $currency"
        } catch (_: Exception) {
            if (symbol.isNotBlank()) "$symbol$amount" else "$amount $fallback"
        }
    }
    
    fun parseAmount(input: String): Long? {
        val cleanInput = input.replace(",", "").replace(" ", "").lowercase()
        
        return when {
            cleanInput.endsWith("k") -> {
                val number = cleanInput.dropLast(1).toDoubleOrNull()
                if (number != null && number >= 0) (number * 1000).toLong() else null
            }
            cleanInput.endsWith("m") -> {
                val number = cleanInput.dropLast(1).toDoubleOrNull()
                if (number != null && number >= 0) (number * 1000000).toLong() else null
            }
            cleanInput.endsWith("b") -> {
                val number = cleanInput.dropLast(1).toDoubleOrNull()
                if (number != null && number >= 0) (number * 1000000000).toLong() else null
            }
            else -> {
                val number = cleanInput.toLongOrNull()
                if (number != null && number >= 0) number else null
            }
        }
    }
    
    fun formatTimeRemaining(expiresAt: java.time.LocalDateTime, langManager: com.hacklab.best_auction.utils.LangManager, player: org.bukkit.entity.Player): String {
        val now = java.time.LocalDateTime.now()
        val duration = java.time.Duration.between(now, expiresAt)
        
        return when {
            duration.isNegative || duration.isZero -> langManager.getMessage(player, "time.expired")
            duration.toDays() > 0 -> {
                val days = duration.toDays()
                val hours = duration.toHours() % 24
                if (hours > 0) {
                    langManager.getMessage(player, "time.days_hours", "$days", "$hours")
                } else {
                    langManager.getMessage(player, "time.days", "$days")
                }
            }
            duration.toHours() > 0 -> {
                val hours = duration.toHours()
                val minutes = (duration.toMinutes() % 60)
                if (minutes > 0) {
                    langManager.getMessage(player, "time.hours_minutes", "$hours", "$minutes")
                } else {
                    langManager.getMessage(player, "time.hours", "$hours")
                }
            }
            duration.toMinutes() > 0 -> {
                langManager.getMessage(player, "time.minutes", "${duration.toMinutes()}")
            }
            else -> {
                langManager.getMessage(player, "time.seconds", "${duration.seconds}")
            }
        }
    }
    
    fun formatDate(dateTime: java.time.LocalDateTime, plugin: com.hacklab.best_auction.Main?): String {
        return try {
            val dateFormat = plugin?.config?.getString("ui.date_format") ?: "yyyy-MM-dd"
            val formatter = java.time.format.DateTimeFormatter.ofPattern(dateFormat)
            dateTime.format(formatter)
        } catch (e: Exception) {
            // Fallback to default format if pattern is invalid
            dateTime.toLocalDate().toString()
        }
    }
}