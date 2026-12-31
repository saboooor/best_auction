package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.AuctionItems
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.Damageable
import org.bukkit.inventory.meta.ItemMeta
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.mockito.Mockito.*
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.*

class SyncItemTest {
    private val file = Files.createTempFile("sync", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val row = transaction(db) {
        SchemaUtils.create(AuctionItems)
        AuctionItems.insert {
            it[sellerUuid] = "seller"
            it[sellerName] = "Seller"
            it[itemData] = "original"
            it[category] = "FOOD"
            it[startPrice] = 20
            it[currentPrice] = 20
            it[listingFee] = 2
            it[expiresAt] = LocalDateTime.now().plusDays(1)
        }
        AuctionItems.selectAll().single()
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun stack(amount: Int = 1) = mock(ItemStack::class.java).also {
        `when`(it.amount).thenReturn(amount)
    }

    @Test
    fun ordinaryItemsDoNotReadAbsentCustomModelData() {
        val item = stack()
        val meta = mock(ItemMeta::class.java)
        `when`(item.type).thenReturn(Material.APPLE)
        `when`(item.itemMeta).thenReturn(meta)
        `when`(meta.displayName).thenReturn("")
        val result = syncItem(row, emptyList()) { item }
        assertEquals("APPLE", result.itemName)
        assertEquals("original", result.itemData)
        assertNull(result.itemCustomModelData)
        verify(meta, never()).customModelData
    }

    @Test
    fun customModelsAndNamesSurvive() {
        val item = stack()
        val meta = mock(ItemMeta::class.java)
        `when`(item.type).thenReturn(Material.APPLE)
        `when`(item.itemMeta).thenReturn(meta)
        `when`(meta.displayName).thenReturn("Special")
        `when`(meta.hasCustomModelData()).thenReturn(true)
        `when`(meta.customModelData).thenReturn(42)
        val result = syncItem(row, emptyList()) { item }
        assertEquals("Special", result.itemName)
        assertEquals(42, result.itemCustomModelData)
    }

    @Test
    fun onlyReadDamageWhenPresentIncludingAnExplicitZero() {
        val item = stack()
        val meta = mock(Damageable::class.java)
        `when`(item.type).thenReturn(Material.DIAMOND_SWORD)
        `when`(item.itemMeta).thenReturn(meta)
        `when`(meta.hasDamageValue()).thenReturn(false, true, true)
        `when`(meta.damage).thenReturn(0, 42)
        assertNull(syncItem(row, emptyList()) { item }.itemDurability)
        verify(meta, never()).damage
        assertEquals(0, syncItem(row, emptyList()) { item }.itemDurability)
        assertEquals(42, syncItem(row, emptyList()) { item }.itemDurability)
    }

    @Test
    fun brokenItemsCannotBeSilentlyOmitted() {
        assertFailsWith<IllegalStateException> { syncItem(row, emptyList()) { null } }
        assertFailsWith<IllegalStateException> { syncItem(row, emptyList()) { stack(64) } }
    }
}
