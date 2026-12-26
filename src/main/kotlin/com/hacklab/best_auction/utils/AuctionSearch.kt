package com.hacklab.best_auction.utils

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Keyed
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.EnchantmentStorageMeta
import java.util.Locale

internal object AuctionSearch {
    private val whitespace = Regex("\\s+")
    private val plainText = PlainTextComponentSerializer.plainText()

    fun matches(item: ItemStack, term: String): Boolean {
        val query = normalize(term)
        if (query.startsWith("lore:")) {
            val text = query.substringAfter(':').trim()
            return text.isNotEmpty() && item.itemMeta?.lore()?.any { it.containsText(text) } == true
        }
        if (query.startsWith("enchant:")) {
            val key = query.substringAfter(':').trim()
            if (key.isEmpty()) return false
            val meta = item.itemMeta ?: return false
            return matchesEnchantment(meta.enchants.keys, key) ||
                (meta is EnchantmentStorageMeta && matchesEnchantment(meta.storedEnchants.keys, key))
        }
        return normalize(item.type.name).contains(query) || item.itemMeta?.displayName()?.containsText(query) == true
    }

    private fun Component.containsText(text: String) = normalize(plainText.serialize(this)).contains(text)

    private fun matchesEnchantment(keys: Set<Keyed>, query: String) = keys.any {
        val key = it.key
        normalize(if (':' in query) key.toString() else key.key).contains(query)
    }

    internal fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
        .replace('_', ' ').replace(whitespace, " ")
}
