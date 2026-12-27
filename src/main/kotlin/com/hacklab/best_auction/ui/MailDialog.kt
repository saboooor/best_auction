package com.hacklab.best_auction.ui

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.commands.checkAuctionAccess
import com.hacklab.best_auction.data.MailItem
import com.hacklab.best_auction.utils.ItemUtils
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import java.time.Duration

object MailDialog {
    private const val PAGE_SIZE = 12
    private data class Button(val label: String, val action: () -> Unit)

    fun open(player: Player, plugin: Main, page: Int = 0) {
        val (mail, current, lastPage, unreadable) = plugin.mailManager.getMailPage(player, page, PAGE_SIZE)
        val buttons = mail.map { item ->
            Button("${name(item)} ×${item.itemStack.amount}") { details(player, plugin, item, current) }
        }.toMutableList()
        if (current > 0) buttons += Button(message(player, plugin, "ui.previous_page")) { open(player, plugin, current - 1) }
        if (current < lastPage) buttons += Button(message(player, plugin, "ui.next_page")) { open(player, plugin, current + 1) }
        buttons += Button(message(player, plugin, "ui.back")) { AuctionUI.openMainUI(player, plugin) }
        val body = when {
            unreadable > 0 -> message(player, plugin, "mail.unreadable_count", unreadable)
            mail.isEmpty() -> message(player, plugin, "mail.no_mail")
            else -> message(player, plugin, "ui.page_info", "${current + 1}", "${lastPage + 1}")
        }
        show(player, plugin, message(player, plugin, "ui.mailbox"), body, buttons)
    }

    private fun details(player: Player, plugin: Main, item: MailItem, page: Int) {
        val body = "${name(item)} ×${item.itemStack.amount}\n" +
            message(player, plugin, "mail.mail_reason", item.reason) + "\n" +
            message(player, plugin, "mail.mail_date", ItemUtils.formatDate(item.createdAt, plugin))
        show(player, plugin, message(player, plugin, "ui.mailbox"), body, listOf(
            Button(message(player, plugin, "mail.collect_button")) {
                if (!plugin.checkAuctionAccess(player)) return@Button
                plugin.mailManager.collectMail(player, item.id)
                open(player, plugin, page)
            },
            Button(message(player, plugin, "ui.back")) { open(player, plugin, page) }
        ))
    }

    private fun name(item: MailItem): String = item.itemStack.itemMeta?.displayName()?.let {
        PlainTextComponentSerializer.plainText().serialize(it)
    } ?: item.itemStack.type.name.lowercase().replace('_', ' ')

    private fun message(player: Player, plugin: Main, key: String, vararg args: Any) =
        plugin.langManager.getMessage(player, key, *args)

    private fun show(player: Player, plugin: Main, title: String, body: String, buttons: List<Button>) {
        if (!player.isOnline) return
        player.closeInventory()
        val shown = showBedrock(player, plugin, "ui.mail_unavailable") {
            val options = buttons.map { it.label to null } + (message(player, plugin, "ui.close") to null)
            menu(title, body, options) { index -> buttons.getOrNull(index)?.let { schedule(player, plugin, it.action) } }
        }
        if (shown) return
        val actions = buttons.map { button ->
            ActionButton.create(Component.text(button.label), null, 300, DialogAction.customClick({ _, audience ->
                if (audience is Player && audience.uniqueId == player.uniqueId) schedule(player, plugin, button.action)
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build()))
        }
        player.showDialog(Dialog.create { builder ->
            builder.empty().base(DialogBase.builder(Component.text(title)).pause(false)
                .body(listOf(DialogBody.plainMessage(Component.text(body), 350))).build())
                .type(DialogType.multiAction(actions,
                    ActionButton.create(Component.text(message(player, plugin, "ui.close")), null, 150, null), 1))
        })
    }
}
