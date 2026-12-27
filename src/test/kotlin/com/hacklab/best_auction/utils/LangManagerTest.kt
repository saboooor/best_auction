package com.hacklab.best_auction.utils

import com.hacklab.best_auction.Main
import org.bukkit.configuration.file.YamlConfiguration
import org.mockito.Mockito.*
import java.nio.file.Files
import java.util.logging.Logger
import kotlin.test.*

class LangManagerTest {
    private val root = Files.createTempDirectory("messages").toFile()
    private lateinit var messages: LangManager

    @BeforeTest
    fun setup() {
        val file = root.resolve("lang/en.yml")
        file.parentFile.mkdirs()
        file.writeText(checkNotNull(javaClass.getResource("/lang/en.yml")).readText())
        val plugin = mock(Main::class.java)
        `when`(plugin.dataFolder).thenReturn(root)
        `when`(plugin.config).thenReturn(YamlConfiguration())
        `when`(plugin.logger).thenReturn(Logger.getAnonymousLogger())
        messages = LangManager(plugin)
    }

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun stringArgumentsAreNotTranslationKeys() {
        assertEquals("Economy provider found: Test", messages.getMessage("general.economy_found", "Test"))
        assertEquals("Cloud sync failed: timeout", messages.getMessage("cloud.sync_failed", "timeout"))
        assertEquals("Gave 10 to Alex.", messages.getMessage("economy.eco_give_success", "Alex", "10"))
    }

    @Test
    fun apostrophesDoNotHideTheNextArgument() {
        assertEquals("Alex's balance: 10", messages.getMessage("en", "economy.balance_other", "Alex", "10"))
        assertEquals("Set Alex's balance to 10.", messages.getMessage("economy.eco_set_success", "Alex", "10"))
    }

    @Test
    fun explicitLocaleAndFallbackStillWork() {
        assertEquals("Your bid", messages.getMessage("en", "ui.your_bid"))
        assertEquals("Your bid", messages.getMessage("unknown", "ui.your_bid"))
    }
}
