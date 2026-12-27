package com.hacklab.best_auction.utils

import org.bukkit.inventory.ItemStack

/** Cache only private templates. Inventory and display callers can freely mutate their copies. */
internal class ItemCache(
    private val maxEntries: Int = 512,
    private val maxPayloadChars: Int = 2 * 1024 * 1024,
    private val decode: (String) -> ItemStack?
) {
    private val templates = LinkedHashMap<String, ItemStack>(16, 0.75f, true)
    private var payloadChars = 0

    fun restore(data: String): ItemStack? {
        if (data.isEmpty()) return null
        if (data.length > maxPayloadChars) return decode(data)
        val cached = synchronized(templates) { templates[data] }
        if (cached != null) return cached.clone()

        // Do not hold the cache lock during Bukkit calls or stream decoding.
        val item = decode(data) ?: return null
        synchronized(templates) {
            if (templates.put(data, item) == null) payloadChars += data.length
            val oldest = templates.keys.iterator()
            while (templates.size > maxEntries || payloadChars > maxPayloadChars) {
                payloadChars -= oldest.next().length
                oldest.remove()
            }
        }
        return item.clone()
    }
}
