package com.hacklab.best_auction.managers

import org.bukkit.configuration.ConfigurationSection

internal class CloudToken(config: ConfigurationSection) {
    class Validation(val value: String) {
        var completed = false
    }

    private var value = config.getString("cloud.api_token").orEmpty().ifBlank {
        config.getString("cloud.api-token").orEmpty()
    }
    private var current: Validation? = null

    @Volatile var validated: String? = null
        private set
    @Volatile var lastSuccess = 0L
        private set

    @Synchronized fun configured() = value.isNotBlank()

    @Synchronized fun replace(token: String) {
        value = token
        current = null
        validated = null
        lastSuccess = 0L
    }

    @Synchronized fun begin(): Validation = Validation(value).also { current = it }

    @Synchronized fun isCurrent(request: Validation) = current === request

    @Synchronized fun complete(request: Validation, valid: Boolean): Boolean {
        if (current !== request || request.completed) return false
        request.completed = true
        validated = if (valid) request.value else null
        if (valid) lastSuccess = System.currentTimeMillis()
        return valid
    }

    companion object {
        fun save(config: ConfigurationSection, token: String) {
            config.set("cloud.api_token", token)
            config.set("cloud.api-token", null)
        }
    }
}
