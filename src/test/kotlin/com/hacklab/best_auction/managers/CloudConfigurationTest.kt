package com.hacklab.best_auction.managers

import com.hacklab.best_auction.Main
import org.bukkit.Bukkit
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.scheduler.BukkitScheduler
import org.mockito.Mockito.*
import java.util.logging.Logger
import kotlin.test.*

class CloudConfigurationTest {
    private val config = YamlConfiguration()

    @Test
    fun disabledCloudWithZeroTimeoutDoesNotPreventStartup() {
        config.set("cloud.enabled", false)
        config.set("cloud.timeout", 0)
        val plugin = mock(Main::class.java)
        `when`(plugin.config).thenReturn(config)
        `when`(plugin.logger).thenReturn(Logger.getAnonymousLogger())
        val scheduler = mock(BukkitScheduler::class.java)
        mockStatic(Bukkit::class.java).use { bukkit ->
            bukkit.`when`<BukkitScheduler> { Bukkit.getScheduler() }.thenReturn(scheduler)
            val manager = CloudEventManager(plugin)
            assertFalse(manager.isCloudEnabled())
            manager.shutdown()
        }
    }

    @Test
    fun invalidTransportAndBatchValuesFallBackOncePerSetting() {
        config.set("cloud.timeout", Long.MAX_VALUE)
        config.set("cloud.retry_attempts", -2)
        config.set("cloud.retry_delay", -1)
        config.set("cloud.sync.batch_size", 0)
        config.set("cloud.sync.batch_delay", "bad")
        val warnings = mutableListOf<String>()
        val options = CloudSettings(config) { warnings.add(it) }
        assertEquals(5000L, options.timeout)
        assertEquals(3, options.retries)
        assertEquals(1000L, options.retryDelay)
        assertEquals(50, options.batchSize)
        assertEquals(1000L, options.batchDelay)
        assertEquals(5, warnings.distinct().size)
    }

    @Test
    fun zeroDelaysAndNoRetriesAreValid() {
        config.set("cloud.timeout", 250)
        config.set("cloud.retry_attempts", 0)
        config.set("cloud.retry_delay", 0)
        config.set("cloud.sync.batch_size", 1)
        config.set("cloud.sync.batch_delay", 0)
        val options = CloudSettings(config) { fail(it) }
        assertEquals(250L, options.timeout)
        assertEquals(0, options.retries)
        assertEquals(0L, options.retryDelay)
        assertEquals(1, options.batchSize)
        assertEquals(0L, options.batchDelay)
    }
}
