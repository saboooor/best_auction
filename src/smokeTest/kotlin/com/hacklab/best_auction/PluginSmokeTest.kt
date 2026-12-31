package com.hacklab.best_auction

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.mockbukkit.mockbukkit.MockBukkit
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.util.jar.JarFile
import kotlin.test.*

class PluginSmokeTest {
    private val artifact = File(System.getProperty("auction.pluginJar"))

    @Test
    fun includesLibrariesAlsoPresentInTheTestRunner() {
        JarFile(artifact).use { jar ->
            for (entry in listOf("kotlin/Unit.class", "kotlin/reflect/full/KClasses.class", "org/sqlite/JDBC.class")) {
                assertNotNull(jar.getEntry(entry), "Missing runtime dependency $entry")
            }
            assertNull(jar.getEntry("org/mockbukkit/mockbukkit/MockBukkit.class"))
        }
    }

    @Test
    fun saleThroughThePackagedPlugin() {
        val server = MockBukkit.mock()
        try {
            val plugin = MockBukkit.loadJar(artifact)
            server.pluginManager.enablePlugin(plugin)
            assertTrue(plugin.isEnabled)
            assertNotSame(javaClass.classLoader, plugin.javaClass.classLoader)

            val seller = server.addPlayer("Seller")
            val bidder = server.addPlayer("Bidder")
            val buyer = server.addPlayer("Buyer")
            val db = File(plugin.dataFolder, "auction.db")
            assertTrue(db.isFile)
            DriverManager.getConnection("jdbc:sqlite:$db").use { connection ->
                fun balance(player: Player) = connection.value(
                    "SELECT balance FROM player_balances WHERE player_uuid = ?", player.uniqueId.toString()
                )

                seller.inventory.setItemInMainHand(ItemStack(Material.DIAMOND))
                assertTrue(seller.performCommand("ah sell 100 250"))
                assertTrue(seller.inventory.itemInMainHand.type.isAir)
                assertEquals(998L, balance(seller))
                val listing = connection.value("SELECT id FROM auction_items WHERE is_active = 1")

                assertTrue(bidder.performCommand("ah bid $listing 120"))
                assertEquals(880L, balance(bidder))
                assertEquals(1L, connection.value("SELECT COUNT(*) FROM auction_items WHERE bid_provider = 'internal'"))
                assertTrue(buyer.performCommand("ah bid $listing 150"))
                assertEquals(850L, balance(buyer))
                assertTrue(buyer.performCommand("ah bid $listing 250"))
                assertEquals(1000L, balance(bidder))
                assertEquals(750L, balance(buyer))
                assertEquals(1248L, balance(seller))
                assertEquals(0L, connection.value("SELECT COUNT(*) FROM auction_items WHERE is_active = 1"))

                val mail = connection.value(
                    "SELECT id FROM mailbox WHERE is_collected = 0 AND player_uuid = ?", buyer.uniqueId.toString()
                )
                repeat(2) { assertTrue(buyer.performCommand("ah mail collect $mail")) }
                assertEquals(Material.DIAMOND, buyer.inventory.itemInMainHand.type)
                val diamonds = buyer.inventory.storageContents.filterNotNull().filter { it.type == Material.DIAMOND }
                assertEquals(1, diamonds.sumOf { it.amount })
                assertEquals(0L, connection.value("SELECT COUNT(*) FROM mailbox WHERE is_collected = 0"))
            }
        } finally {
            MockBukkit.unmock()
        }
    }

    private fun Connection.value(sql: String, playerId: String? = null): Long = prepareStatement(sql).use { stmt ->
        if (playerId != null) stmt.setString(1, playerId)
        stmt.executeQuery().use { rows ->
            assertTrue(rows.next(), "Missing result for $sql")
            val value = rows.getLong(1)
            assertFalse(rows.next(), "Unexpected duplicate result for $sql")
            value
        }
    }
}
