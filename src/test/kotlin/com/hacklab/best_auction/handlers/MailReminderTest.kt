package com.hacklab.best_auction.handlers

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.database.MailBox
import com.hacklab.best_auction.utils.LangManager
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Server
import org.bukkit.command.PluginCommand
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.scheduler.BukkitScheduler
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.mockito.Mockito.*
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class MailReminderTest {
    private val file = Files.createTempFile("reminders", ".db")
    private val db = Database.connect("jdbc:sqlite:$file", "org.sqlite.JDBC")
    private val owner = UUID.randomUUID()
    private val plugin = mock(Main::class.java)
    private val scheduler = mock(BukkitScheduler::class.java)
    private val player = mock(Player::class.java)
    private val command = mock(PluginCommand::class.java)
    private val event = mock(PlayerJoinEvent::class.java)
    private val lang = mock(LangManager::class.java)
    private val config = YamlConfiguration()
    private val listener = MailReminder(plugin)

    @BeforeTest
    fun setup() {
        transaction(db) { SchemaUtils.create(MailBox) }
        val server = mock(Server::class.java)
        `when`(plugin.server).thenReturn(server)
        `when`(plugin.isEnabled).thenReturn(true)
        `when`(plugin.langManager).thenReturn(lang)
        `when`(plugin.config).thenReturn(config)
        `when`(plugin.getCommand("auction")).thenReturn(command)
        `when`(command.testPermissionSilent(player)).thenReturn(true)
        `when`(server.scheduler).thenReturn(scheduler)
        `when`(event.player).thenReturn(player)
        `when`(player.uniqueId).thenReturn(owner)
        `when`(player.isOnline).thenReturn(true)
        doAnswer { it.getArgument<Runnable>(1).run(); null }.`when`(scheduler)
            .runTaskLaterAsynchronously(eq(plugin), any(Runnable::class.java), eq(20L))
        doAnswer { it.getArgument<Runnable>(1).run(); null }.`when`(scheduler)
            .runTask(eq(plugin), any(Runnable::class.java))
    }

    @AfterTest
    fun close() {
        TransactionManager.closeAndUnregister(db)
        Files.delete(file)
    }

    private fun mail(to: UUID = owner, collected: Boolean = false) = transaction(db) {
        MailBox.insert {
            it[playerUuid] = to.toString()
            it[playerName] = "Alex"
            it[reason] = "Expired"
            it[itemData] = "not decoded for reminders"
            it[isCollected] = collected
        }
    }

    @Test
    fun linkShowsOnlyPendingDeliveriesForThisPlayer() {
        repeat(2) { mail() }
        mail(collected = true)
        mail(UUID.randomUUID())
        `when`(lang.getMessage(player, "mail.join_reminder", "2")).thenReturn("Two deliveries")
        listener.onJoin(event)
        verify(player).sendMessage(Component.text("Two deliveries", NamedTextColor.YELLOW)
            .clickEvent(ClickEvent.runCommand("/ah mail")))
        assertEquals(2L, pendingMailCount(owner))
    }

    @Test
    fun emptyMailboxSchedulesNoMessage() {
        mail(collected = true)
        listener.onJoin(event)
        verify(scheduler, never()).runTask(eq(plugin), any(Runnable::class.java))
        verifyNoInteractions(lang)
    }

    @Test
    fun disabledOrRestrictedPlayersSkipTheQuery() {
        config.set("mail.notify_on_join", false)
        listener.onJoin(event)
        config.set("mail.notify_on_join", true)
        `when`(command.testPermissionSilent(player)).thenReturn(false)
        listener.onJoin(event)
        verifyNoInteractions(scheduler)
    }

    @Test
    fun shutdownBetweenTheEnabledCheckAndSchedulingDropsTheReminder() {
        mail()
        `when`(plugin.isEnabled).thenReturn(true, false)
        doThrow(IllegalPluginAccessException("Plugin disabled")).`when`(scheduler)
            .runTask(eq(plugin), any(Runnable::class.java))
        listener.onJoin(event)
        verifyNoInteractions(lang)
    }

    @Test
    fun aDisconnectOrPermissionChangeSuppressesLateDelivery() {
        mail()
        `when`(player.isOnline).thenReturn(false, true)
        `when`(command.testPermissionSilent(player)).thenReturn(true, true, false)
        repeat(2) { listener.onJoin(event) }
        verifyNoInteractions(lang)
    }
}
