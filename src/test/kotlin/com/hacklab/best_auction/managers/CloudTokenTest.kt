package com.hacklab.best_auction.managers

import org.bukkit.configuration.file.YamlConfiguration
import kotlin.test.*

class CloudTokenTest {
    @Test
    fun commandTokenSurvivesReloadAndReplacesLegacyKey() {
        val config = YamlConfiguration()
        config.set("cloud.api_token", "")
        config.set("cloud.api-token", "legacy")
        assertEquals("legacy", CloudToken(config).begin().value)
        CloudToken.save(config, "new")
        val loaded = YamlConfiguration().apply { loadFromString(config.saveToString()) }
        assertFalse(loaded.contains("cloud.api-token"))
        assertEquals("new", CloudToken(loaded).begin().value)
    }

    @Test
    fun staleSuccessCannotValidateAReplacementEvenAfterSwitchingBack() {
        val token = CloudToken(YamlConfiguration())
        token.replace("first")
        val request = token.begin()
        token.replace("second")
        token.replace("first")
        assertFalse(token.complete(request, true))
        assertNull(token.validated)
    }

    @Test
    fun delayedCommandRepliesBelongOnlyToTheCurrentValidation() {
        val token = CloudToken(YamlConfiguration())
        token.replace("first")
        val first = token.begin()
        assertTrue(token.complete(first, true))
        assertTrue(token.isCurrent(first))
        assertFalse(token.complete(first, false))
        assertEquals("first", token.validated)
        val second = token.begin()
        assertFalse(token.isCurrent(first))
        assertFalse(token.complete(second, false))
        assertTrue(token.isCurrent(second))
        token.replace("new")
        assertFalse(token.isCurrent(second))
    }

    @Test
    fun latestValidationWinsAndRotationInvalidatesImmediately() {
        val token = CloudToken(YamlConfiguration())
        token.replace("current")
        val stale = token.begin()
        assertTrue(token.complete(token.begin(), true))
        assertFalse(token.complete(stale, false))
        assertEquals("current", token.validated)
        token.replace("replacement")
        assertNull(token.validated)
        assertEquals(0L, token.lastSuccess)
    }
}
