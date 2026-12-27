package com.hacklab.best_auction.utils

import com.hacklab.best_auction.Main

/** A quote must keep the full amount even when a compact price would round it. */
internal fun Main.formatQuote(amount: Long): String {
    val economy = getEconomyProvider()
    return try {
        if (config.getBoolean("currency.use_vault_format", true)) {
            economy?.format(amount.toDouble())?.takeIf { it.isNotBlank() } ?: amount.toString()
        } else {
            val symbol = config.getString("currency.currency_symbol").orEmpty()
            if (symbol.isNotBlank()) return "$symbol$amount"
            val currency = economy?.currencyNamePlural()?.takeIf { it.isNotBlank() }
                ?: config.getString("currency.fallback_currency", "gil")
            "$amount $currency"
        }
    } catch (_: Exception) {
        amount.toString()
    }
}
