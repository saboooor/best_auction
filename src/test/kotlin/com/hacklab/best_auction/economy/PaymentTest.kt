package com.hacklab.best_auction.economy

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.commands.EconomyCommand
import com.hacklab.best_auction.utils.LangManager
import org.bukkit.Server
import org.bukkit.command.Command
import com.hacklab.best_auction.database.PlayerBalances
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.mockito.Mockito.*
import java.nio.file.Files
import java.util.UUID
import java.util.logging.Logger
import kotlin.test.*

class PaymentTest {
    private val file = Files.createTempFile("balances", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val from = player("Sender")
    private val to = player("Recipient")
    private val plugin = mock(Main::class.java)
    private val economy = InternalEconomy(plugin)

    private fun player(name: String) = mock(Player::class.java).also {
        `when`(it.uniqueId).thenReturn(UUID.randomUUID())
        `when`(it.name).thenReturn(name)
    }

    @BeforeTest
    fun setup() {
        TransactionManager.defaultDatabase = db
        transaction { SchemaUtils.create(PlayerBalances) }
        `when`(plugin.config).thenReturn(YamlConfiguration())
        `when`(plugin.logger).thenReturn(Logger.getAnonymousLogger())
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    @Test
    fun invalidAmountsCannotChangeBalances() {
        for (amount in listOf(-5.0, Double.NaN, Double.POSITIVE_INFINITY, 0.5, Long.MAX_VALUE.toDouble())) {
            assertFalse(economy.withdrawPlayer(from, amount))
            assertFalse(economy.depositPlayer(from, amount))
        }
        assertEquals(1000.0, economy.getBalance(from))
    }

    @Test
    fun internalPaymentsMoveFundsTogetherOrNotAtAll() {
        assertTrue(economy.transfer(from, to, 200))
        assertFalse(economy.transfer(from, to, 801))
        assertEquals(800.0, economy.getBalance(from))
        assertEquals(1200.0, economy.getBalance(to))
        economy.setBalance(to, Long.MAX_VALUE)
        assertFalse(economy.transfer(from, to, 10))
        assertEquals(800.0, economy.getBalance(from))
        transaction {
            val row = PlayerBalances.select { PlayerBalances.playerUuid eq to.uniqueId.toString() }.single()
            assertEquals(Long.MAX_VALUE, row[PlayerBalances.balance])
        }
    }

    @Test
    fun aFailedPaymentCannotRollBackTheEnclosingBalanceChange() {
        assertTrue(economy.setBalance(to, Long.MAX_VALUE))
        transaction {
            assertTrue(economy.setBalance(from, 900))
            assertFalse(economy.transfer(from, to, 10))
        }
        assertEquals(900.0, economy.getBalance(from))
    }

    @Test
    fun aNestedPaymentDoesNotContactAnExternalProvider() {
        val provider = mock(EconomyProvider::class.java)
        transaction {
            assertFalse(provider.transfer(from, to, 50))
        }
        verifyNoInteractions(provider)
    }

    @Test
    fun externalRejectionRefundsTheSenderOnce() {
        val provider = mock(EconomyProvider::class.java)
        `when`(provider.withdrawPlayer(from, 50.0)).thenReturn(true)
        `when`(provider.depositPlayer(to, 50.0)).thenReturn(false)
        `when`(provider.depositPlayer(from, 50.0)).thenReturn(true)
        assertFalse(provider.transfer(from, to, 50))
        verify(provider).depositPlayer(from, 50.0)
    }

    @Test
    fun providerFailuresBeforeAndAfterATransferDoNotInviteADuplicatePayment() {
        val provider = mock(EconomyProvider::class.java)
        val server = mock(Server::class.java)
        val lang = mock(LangManager::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(plugin.langManager).thenReturn(lang)
        `when`(plugin.getEconomyProvider()).thenReturn(provider)
        `when`(server.getPlayerExact("Recipient")).thenReturn(to)
        `when`(provider.has(from, 50.0)).thenThrow(IllegalStateException("Offline")).thenReturn(true)
        `when`(provider.withdrawPlayer(from, 50.0)).thenReturn(true)
        `when`(provider.depositPlayer(to, 50.0)).thenReturn(true)
        `when`(provider.format(50.0)).thenThrow(IllegalStateException("Format failed"))
        val handler = EconomyCommand(plugin, EconomyCommand.CommandType.PAY)
        fun pay() = handler.onCommand(from, mock(Command::class.java), "pay", arrayOf("Recipient", "50"))
        assertTrue(pay())
        verify(provider, never()).withdrawPlayer(from, 50.0)
        verify(lang).sendErrorMessage(from, "general.unknown_error")
        assertTrue(pay())
        verify(provider).withdrawPlayer(from, 50.0)
        verify(provider).depositPlayer(to, 50.0)
        verify(lang).getMessage(from, "economy.pay_success", "Recipient", "50")
        verify(lang).getMessage(to, "economy.pay_received", "Sender", "50")
    }

    @Test
    fun failedCompensationRequiresReview() {
        val provider = mock(EconomyProvider::class.java)
        `when`(provider.withdrawPlayer(from, 50.0)).thenReturn(true)
        assertFailsWith<IllegalStateException> { provider.transfer(from, to, 50) }
    }
}
