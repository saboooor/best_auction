package com.hacklab.best_auction.managers

import com.hacklab.best_auction.utils.ItemUtils
import org.bukkit.configuration.ConfigurationSection
import java.math.BigDecimal

/** A null quote means the configured fee is invalid. Never guess how much to charge. */
internal fun listingFee(config: ConfigurationSection, price: Long, fullStack: Boolean): Long? {
    when (config.getString("auction.listing_fee_mode", "legacy")?.lowercase()) {
        "legacy" -> return ItemUtils.calculateFee(price, fullStack)
        "percentage" -> Unit
        else -> return null
    }
    val rate = (config.get("auction.listing_fee_rate") ?: 0.05).toString().toBigDecimalOrNull() ?: return null
    val min = (config.get("auction.min_listing_fee") ?: 10).toString().toLongOrNull() ?: return null
    val max = (config.get("auction.max_listing_fee") ?: 1000).toString().toLongOrNull() ?: return null
    if (rate !in BigDecimal.ZERO..BigDecimal.ONE || rate.scale() > 18) return null
    // The economy API accepts amounts as doubles.
    if (min < 0 || max < min || max > 9_007_199_254_740_991L) return null
    return BigDecimal.valueOf(price).multiply(rate).toLong().coerceIn(min, max)
}
