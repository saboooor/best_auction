package com.hacklab.best_auction.managers

import org.bukkit.configuration.ConfigurationSection

/** Read these options once so a bad value is reported only once, before any requests. */
internal class CloudSettings(config: ConfigurationSection, warn: (String) -> Unit) {
    val timeout: Long
    val retries: Int
    val retryDelay: Long
    val batchSize: Int
    val batchDelay: Long

    init {
        fun read(key: String, default: Long, range: LongRange): Long {
            val raw = config.get("cloud.$key") ?: return default
            val value = raw.toString().toLongOrNull()
            if (value != null && value in range) return value
            warn("Invalid cloud.$key. Using $default.")
            return default
        }

        // Sync requests double the regular timeout.
        timeout = read("timeout", 5000, 1L..Long.MAX_VALUE / 2)
        retries = read("retry_attempts", 3, 0L..Int.MAX_VALUE.toLong()).toInt()
        retryDelay = read("retry_delay", 1000, 0L..Long.MAX_VALUE)
        batchSize = read("sync.batch_size", 50, 1L..Int.MAX_VALUE.toLong()).toInt()
        batchDelay = read("sync.batch_delay", 1000, 0L..Long.MAX_VALUE)
    }
}
