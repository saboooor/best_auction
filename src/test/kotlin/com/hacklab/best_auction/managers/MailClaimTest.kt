package com.hacklab.best_auction.managers

import com.hacklab.best_auction.database.MailBox
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.mockito.Mockito.*
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class MailClaimTest {
    private val file = Files.createTempFile("mail", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val owner = UUID.randomUUID()
    private val inventory = mock(PlayerInventory::class.java)
    private val item = mock(ItemStack::class.java)
    private val mailId = transaction(db) {
        SchemaUtils.create(MailBox)
        MailBox.insertAndGetId {
            it[playerUuid] = owner.toString()
            it[playerName] = "Player"
            it[itemData] = "data"
            it[reason] = "Purchase"
        }.value
    }

    @BeforeTest
    fun setup() {
        TransactionManager.defaultDatabase = db
        `when`(inventory.storageContents).thenReturn(arrayOfNulls<ItemStack>(1))
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    @Test
    fun partialDeliveryRestoresStorageAndLeavesMailClaimable() {
        val previous = mock(ItemStack::class.java)
        val copy = mock(ItemStack::class.java)
        `when`(previous.clone()).thenReturn(copy)
        `when`(inventory.storageContents).thenReturn(arrayOf(previous))
        `when`(inventory.addItem(item)).thenReturn(hashMapOf(0 to item), hashMapOf())
        assertEquals(Claim.FULL, claimMail(inventory, owner, mailId) { item })
        verify(inventory).storageContents = arrayOf(copy)
        assertEquals(Claim.COLLECTED, claimMail(inventory, owner, mailId) { item })
        assertEquals(Claim.UNAVAILABLE, claimMail(inventory, owner, mailId) { item })
        verify(inventory, times(2)).addItem(item)
    }

    @Test
    fun wrongOwnerAndUnreadableDataDoNotConsumeMail() {
        assertEquals(Claim.UNAVAILABLE, claimMail(inventory, UUID.randomUUID(), mailId) { fail("Wrong owner") })
        assertEquals(Claim.UNREADABLE, claimMail(inventory, owner, mailId) { null })
        transaction { assertFalse(MailBox.selectAll().single()[MailBox.isCollected]) }
        verifyNoInteractions(inventory)
    }

    @Test
    fun aClaimCannotShareAnotherTransactionsRollback() {
        transaction {
            assertFailsWith<IllegalStateException> { claimMail(inventory, owner, mailId) { item } }
            assertFalse(MailBox.selectAll().single()[MailBox.isCollected])
            verifyNoInteractions(inventory)
        }
        assertEquals(Claim.COLLECTED, claimMail(inventory, owner, mailId) { item })
    }

    @Test
    fun inventoryFailureIsNotReplayed() {
        `when`(inventory.addItem(item)).thenThrow(IllegalStateException("inventory offline"))
        assertFailsWith<IllegalStateException> { claimMail(inventory, owner, mailId) { item } }
        verify(inventory).addItem(item)
        verify(inventory).storageContents = arrayOfNulls<ItemStack>(1)
        transaction { assertFalse(MailBox.selectAll().single()[MailBox.isCollected]) }
    }
}
