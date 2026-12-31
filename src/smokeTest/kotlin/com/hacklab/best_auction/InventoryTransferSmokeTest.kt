package com.hacklab.best_auction

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.configuration.serialization.DelegateDeserialization
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.inventory.ItemStackMock
import org.mockbukkit.mockbukkit.simulate.entity.PlayerSimulation
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.util.logging.Handler
import java.util.logging.LogRecord
import kotlin.test.*

class InventoryTransferSmokeTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: Plugin
    private lateinit var seller: Player
    private lateinit var bidder: PlayerMock
    private lateinit var db: Connection

    @BeforeTest
    fun start() {
        server = MockBukkit.mock()
        plugin = MockBukkit.loadJar(File(System.getProperty("auction.pluginJar")))
        server.pluginManager.enablePlugin(plugin)
        seller = server.addPlayer("Seller")
        bidder = server.addPlayer("Bidder")
        db = DriverManager.getConnection("jdbc:sqlite:${File(plugin.dataFolder, "auction.db")}")
        seller.inventory.setItemInMainHand(ItemStack(Material.EMERALD))
        assertTrue(seller.performCommand("ah sell 100"))
    }

    @AfterTest
    fun stop() {
        if (::db.isInitialized) db.close()
        MockBukkit.unmock()
    }

    private fun value(sql: String): Int = db.createStatement().use { statement ->
        statement.executeQuery(sql).use {
            assertTrue(it.next(), sql)
            val result = it.getInt(1)
            assertFalse(it.next(), sql)
            result
        }
    }

    // Opening the bidder's account logs synchronously inside the bid transaction.
    // Dispatch a second command before the bid commits or rolls back.
    private fun duringBid(command: String, amount: Int = 2000, actor: Player = seller) {
        val listing = value("SELECT id FROM auction_items WHERE is_active = 1")
        val listener = object : Handler() {
            var called = false
            override fun publish(record: LogRecord) {
                if (called || !record.message.contains(bidder.name)) return
                called = true
                assertTrue(actor.performCommand(command))
            }
            override fun flush() {}
            override fun close() {}
        }
        plugin.logger.addHandler(listener)
        try {
            assertTrue(bidder.performCommand("ah bid $listing $amount"))
        } finally {
            plugin.logger.removeHandler(listener)
        }
        assertTrue(listener.called, "Missing account creation callback")
        if (amount > 1000) {
            assertEquals(0, value("SELECT COUNT(*) FROM bids"))
            assertEquals(100, value("SELECT current_price FROM auction_items WHERE is_active = 1"))
        }
    }

    private fun returnedStack(stack: ItemStack = ItemStack(Material.DIAMOND, 64)): Int {
        seller.inventory.setItemInMainHand(stack)
        assertTrue(seller.performCommand("ah sell 150"))
        assertTrue(seller.inventory.itemInMainHand.type.isAir)
        val id = value("SELECT id FROM auction_items WHERE start_price = 150")
        assertTrue(seller.performCommand("ah cancel $id"))
        return value("SELECT id FROM mailbox WHERE is_collected = 0")
    }

    private fun fillInventory() {
        // MockBukkit tries every slot, including those outside normal storage.
        val inventory = seller.inventory
        inventory.contents = Array(inventory.size) { ItemStack(Material.STONE, 64) }
        assertTrue(inventory.contents.all { it != null && !it.type.isAir })
    }

    private fun diamonds() = seller.inventory.storageContents.filterNotNull()
        .filter { it.type == Material.DIAMOND }.sumOf { it.amount }

    private fun damageListing() {
        db.createStatement().use {
            assertEquals(1, it.executeUpdate("UPDATE auction_items SET item_data = 'unreadable', buyout_price = 250"))
        }
    }

    @Test
    fun anUnreadableItemCannotTakeABidOrBuyoutById() {
        val listing = value("SELECT id FROM auction_items")
        damageListing()
        assertTrue(bidder.performCommand("ah balance"))
        assertTrue(bidder.performCommand("ah search emerald"))
        assertNull(bidder.openInventory.topInventory.getItem(0))

        for (amount in listOf(150, 250)) {
            assertTrue(bidder.performCommand("ah bid $listing $amount"))
            assertEquals(1000, value("SELECT balance FROM player_balances WHERE player_name = 'Bidder'"))
            assertEquals(0, value("SELECT COUNT(*) FROM bids"))
            assertEquals(100, value("SELECT current_price FROM auction_items WHERE is_active = 1 AND bid_provider IS NULL"))
            assertEquals(0, value("SELECT COUNT(*) FROM mailbox"))
        }
    }

    @Test
    fun aDamagedListingCannotTakeMoreMoneyFromAnExistingBidder() {
        val listing = value("SELECT id FROM auction_items")
        assertTrue(bidder.performCommand("ah bid $listing 150"))
        damageListing()

        assertTrue(bidder.performCommand("ah bid $listing 200"))
        assertEquals(850, value("SELECT balance FROM player_balances WHERE player_name = 'Bidder'"))
        assertEquals(150, value("SELECT bid_amount FROM bids"))
        assertEquals(150, value("SELECT current_price FROM auction_items WHERE bid_provider = 'internal'"))
    }

    @Test
    fun aBidderCanStillCancelFromMyBidsWhenTheItemBecomesUnreadable() {
        val listing = value("SELECT id FROM auction_items")
        assertTrue(bidder.performCommand("ah bid $listing 150"))
        damageListing()
        seller.inventory.setItemInMainHand(ItemStack(Material.DIAMOND))
        assertTrue(seller.performCommand("ah sell 50"))
        val other = value("SELECT id FROM auction_items WHERE id <> $listing")
        assertTrue(bidder.performCommand("ah bid $other 75"))

        // MockBukkit does not render the native main menu. Open its My Bids action in the JAR.
        val ui = plugin.javaClass.classLoader.loadClass("com.hacklab.best_auction.ui.AuctionUI")
            .getField("Companion").get(null)
        ui.javaClass.getMethod("openMyBidsUI", Player::class.java, plugin.javaClass, Int::class.javaPrimitiveType)
            .invoke(ui, bidder, plugin, 0)
        val view = bidder.openInventory
        assertEquals(Material.DIAMOND, view.topInventory.getItem(0)?.type)
        val missing = assertNotNull(view.topInventory.getItem(1))
        assertEquals(Material.BARRIER, missing.type)
        val text = PlainTextComponentSerializer.plainText()
        assertContains(text.serialize(assertNotNull(missing.itemMeta.displayName())), "#$listing")
        val lore = assertNotNull(missing.itemMeta.lore()).map { text.serialize(it) }
        assertTrue(lore.any { "150" in it })
        assertTrue(lore.any { "Right click to cancel bid" in it })
        repeat(2) { assertTrue(PlayerSimulation(bidder).simulateInventoryClick(view, ClickType.RIGHT, 1).isCancelled) }
        server.scheduler.performOneTick()

        assertEquals(Material.DIAMOND, bidder.openInventory.topInventory.getItem(0)?.type)
        assertNull(bidder.openInventory.topInventory.getItem(1))
        assertEquals(925, value("SELECT balance FROM player_balances WHERE player_name = 'Bidder'"))
        assertEquals(other, value("SELECT auction_item_id FROM bids"))
        assertEquals(100, value("SELECT current_price FROM auction_items WHERE is_active = 1 AND bid_provider IS NULL"))
        assertEquals(0, value("SELECT COUNT(*) FROM mailbox"))
    }

    @Test
    fun disablingThePluginClosesOnlyAuctionInventories() {
        val originalView = bidder.openInventory.type
        assertTrue(bidder.performCommand("ah search emerald"))
        val display = bidder.openInventory.topInventory
        assertEquals(Material.EMERALD, display.getItem(0)?.type)

        val chest = server.createInventory(null, display.size, bidder.openInventory.title())
        seller.openInventory(chest)

        server.pluginManager.disablePlugin(plugin)

        assertFalse(plugin.isEnabled)
        assertSame(chest, seller.openInventory.topInventory)
        assertEquals(originalView, bidder.openInventory.type)
        assertTrue(bidder.inventory.itemInMainHand.type.isAir)
        assertEquals(1, value("SELECT COUNT(*) FROM auction_items WHERE is_active = 1"))
    }

    // Bukkit can serialize a custom stack even when its class is not registered for reading.
    private class UnregisteredStack : ItemStackMock(Material.DIAMOND) {
        override fun clone(): ItemStack = UnregisteredStack()
    }

    @Test
    fun aStackThatCannotBeReadBackStaysWithItsSeller() {
        val item = UnregisteredStack()
        seller.inventory.setItemInMainHand(item)
        assertTrue(seller.performCommand("ah sell 150"))
        assertTrue(bidder.performCommand("ah search diamond"))
        assertNull(bidder.openInventory.topInventory.getItem(0))
        assertEquals(item, seller.inventory.itemInMainHand)
        assertEquals(998, value("SELECT balance FROM player_balances WHERE player_name = 'Seller'"))
        assertEquals(1, value("SELECT COUNT(*) FROM auction_items"))
    }

    @DelegateDeserialization(ItemStack::class)
    private class PartialStack : ItemStackMock(Material.DIAMOND, 64) {
        override fun clone(): ItemStack = PartialStack()
        override fun serialize(): MutableMap<String, Any> = ItemStack(Material.DIAMOND).serialize()
    }

    @Test
    fun aStackThatLosesItemsWhenStoredStaysWithItsSeller() {
        seller.inventory.setItemInMainHand(PartialStack())
        assertTrue(seller.performCommand("ah sell 150"))
        assertEquals(64, diamonds())
        assertEquals(998, value("SELECT balance FROM player_balances WHERE player_name = 'Seller'"))
        assertEquals(1, value("SELECT COUNT(*) FROM auction_items"))
    }

    @Test
    fun aNamedStackReturnsFromMailWithItsOriginalMetadata() {
        val stack = ItemStack(Material.DIAMOND, 64)
        val meta = stack.itemMeta
        meta.displayName(Component.text("Treasure"))
        meta.lore(listOf(Component.text("Found in a cave")))
        stack.itemMeta = meta
        val mail = returnedStack(stack)
        assertTrue(seller.performCommand("ah mail collect $mail"))
        assertEquals(stack, seller.inventory.itemInMainHand)
    }

    @Test
    fun aStoredStackSmallerThanAdvertisedCannotBeBoughtOrReturned() {
        val listing = value("SELECT id FROM auction_items")
        db.createStatement().use {
            assertEquals(1, it.executeUpdate("UPDATE auction_items SET quantity = 64, buyout_price = 250"))
        }
        assertTrue(bidder.performCommand("ah balance"))
        assertTrue(bidder.performCommand("ah bid $listing 250"))
        assertEquals(1000, value("SELECT balance FROM player_balances WHERE player_name = 'Bidder'"))
        assertTrue(seller.performCommand("ah cancel $listing"))
        assertEquals(0, value("SELECT COUNT(*) FROM mailbox"))
        assertEquals(1, value("SELECT COUNT(*) FROM auction_items WHERE is_active = 1 AND quantity = 64"))
        assertTrue(bidder.performCommand("ah search emerald"))
        assertNull(bidder.openInventory.topInventory.getItem(0))
    }

    @Test
    fun expiryWaitsForTheAdvertisedQuantityAndThenSettlesOnce() {
        val listing = value("SELECT id FROM auction_items")
        assertTrue(bidder.performCommand("ah bid $listing 150"))
        db.createStatement().use {
            assertEquals(1, it.executeUpdate("UPDATE auction_items SET quantity = 64, expires_at = '2000-01-01 00:00:00.000'"))
        }
        server.scheduler.performTicks(6001)
        assertEquals(0, value("SELECT COUNT(*) FROM mailbox"))
        assertEquals(150, value("SELECT bid_amount FROM bids"))
        assertEquals(998, value("SELECT balance FROM player_balances WHERE player_name = 'Seller'"))

        db.createStatement().use { assertEquals(1, it.executeUpdate("UPDATE auction_items SET quantity = 1")) }
        server.scheduler.performTicks(12000)
        assertEquals(0, value("SELECT COUNT(*) FROM bids"))
        assertEquals(1148, value("SELECT balance FROM player_balances WHERE player_name = 'Seller'"))
        assertEquals(850, value("SELECT balance FROM player_balances WHERE player_name = 'Bidder'"))
        val mail = value("SELECT id FROM mailbox")
        assertTrue(bidder.performCommand("ah mail collect $mail"))
        assertEquals(ItemStack(Material.EMERALD), bidder.inventory.itemInMainHand)
    }

    @Test
    fun anExpiredListingFreesItsSlotBeforeTheNextSweep() {
        plugin.config.set("auction.max_player_listings", 1)
        seller.inventory.setItemInMainHand(ItemStack(Material.DIAMOND))
        assertTrue(seller.performCommand("ah sell 150"))
        assertEquals(Material.DIAMOND, seller.inventory.itemInMainHand.type)
        db.createStatement().use {
            assertEquals(1, it.executeUpdate("UPDATE auction_items SET expires_at = '2000-01-01 00:00:00.000'"))
        }
        assertTrue(seller.performCommand("ah sell 150"))
        assertTrue(seller.inventory.itemInMainHand.type.isAir)
        assertEquals(2, value("SELECT COUNT(*) FROM auction_items"))
        assertEquals(996, value("SELECT balance FROM player_balances WHERE player_name = 'Seller'"))
    }

    @Test
    fun anExpiredListingDisappearsFromSearchBeforeTheNextSweep() {
        assertTrue(bidder.performCommand("ah search emerald"))
        assertEquals(Material.EMERALD, bidder.openInventory.topInventory.getItem(0)?.type)
        db.createStatement().use {
            assertEquals(1, it.executeUpdate("UPDATE auction_items SET expires_at = '2000-01-01 00:00:00.000'"))
        }
        assertTrue(bidder.performCommand("ah search emerald"))
        assertNull(bidder.openInventory.topInventory.getItem(0))
        assertEquals(1, value("SELECT COUNT(*) FROM auction_items WHERE is_active = 1"))
    }

    @Test
    fun aPartialClaimRestoresTheExistingStackAndAllowsOneRetry() {
        val mail = returnedStack()
        fillInventory()
        seller.inventory.setItem(0, ItemStack(Material.DIAMOND, 63))

        assertTrue(seller.performCommand("ah mail collect $mail"))
        assertEquals(63, diamonds())
        assertEquals(1, value("SELECT COUNT(*) FROM mailbox WHERE is_collected = 0"), "Missing unclaimed mail")

        seller.inventory.setItem(1, null)
        repeat(2) { assertTrue(seller.performCommand("ah mail collect $mail")) }
        assertEquals(127, diamonds())
        assertEquals(0, value("SELECT COUNT(*) FROM mailbox WHERE is_collected = 0"))
    }

    @Test
    fun aRejectedNestedBidCannotLeaveTheFirstBidderChargedWithoutABid() {
        val challenger = server.addPlayer("Challenger")
        val id = value("SELECT id FROM auction_items")
        duringBid("ah bid $id 2000", amount = 200, actor = challenger)
        assertEquals(800, value("SELECT balance FROM player_balances WHERE player_name = 'Bidder'"))
        assertEquals(1, value("SELECT COUNT(*) FROM bids WHERE bidder_name = 'Bidder' AND bid_amount = 200"))
        assertEquals(200, value("SELECT current_price FROM auction_items WHERE is_active = 1"))

        assertTrue(challenger.performCommand("ah bid $id 250"))
        assertEquals(750, value("SELECT balance FROM player_balances WHERE player_name = 'Challenger'"))
        assertEquals(2, value("SELECT COUNT(*) FROM bids"))
    }

    @Test
    fun aFullInventoryCannotRollBackAnotherPlayersFundedBid() {
        val mail = returnedStack()
        fillInventory()
        duringBid("ah mail collect $mail", amount = 200)
        assertEquals(800, value("SELECT balance FROM player_balances WHERE player_name = 'Bidder'"))
        assertEquals(1, value("SELECT COUNT(*) FROM bids WHERE bid_amount = 200"), "Missing funded bid")
        assertEquals(200, value("SELECT current_price FROM auction_items WHERE is_active = 1"))
        assertEquals(1, value("SELECT COUNT(*) FROM mailbox WHERE is_collected = 0"), "Missing unclaimed mail")
    }

    @Test
    fun cannotCollectTheSameStackAgainAfterRollback() {
        val mail = returnedStack()
        duringBid("ah mail collect $mail")
        assertEquals(1, value("SELECT COUNT(*) FROM mailbox WHERE is_collected = 0"), "Missing unclaimed mail")
        repeat(2) { assertTrue(seller.performCommand("ah mail collect $mail")) }
        assertEquals(64, diamonds())
        assertEquals(0, value("SELECT COUNT(*) FROM mailbox WHERE is_collected = 0"))
    }

    @Test
    fun cannotLoseAStackWhenTheEnclosingBidFails() {
        val stack = ItemStack(Material.DIAMOND, 64)
        seller.inventory.setItemInMainHand(stack)
        duringBid("ah sell 150")
        assertEquals(1, value("SELECT COUNT(*) FROM auction_items"))
        assertEquals(stack, seller.inventory.itemInMainHand)
        assertEquals(998, value("SELECT balance FROM player_balances WHERE player_name = 'Seller'"))

        assertTrue(seller.performCommand("ah sell 150"))
        assertTrue(seller.inventory.itemInMainHand.type.isAir)
        assertEquals(64, value("SELECT quantity FROM auction_items WHERE start_price = 150"))
        assertEquals(994, value("SELECT balance FROM player_balances WHERE player_name = 'Seller'"))
    }
}
