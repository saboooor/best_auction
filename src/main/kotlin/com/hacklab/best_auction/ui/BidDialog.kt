package com.hacklab.best_auction.ui

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.commands.checkAuctionAccess
import com.hacklab.best_auction.data.AuctionItem
import com.hacklab.best_auction.utils.ItemUtils
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.entity.Player
import java.time.Duration

object BidDialog {
    fun open(player: Player, plugin: Main, auction: AuctionItem, changing: Boolean = false,
             initial: String = "", error: String? = null) {
        if (!player.isOnline) return
        plugin.bidHandler.clearPending(player)
        fun message(key: String, vararg args: Any) = plugin.langManager.getMessage(player, key, *args)
        fun price(amount: Long) = ItemUtils.formatPriceWithCurrency(amount, plugin.getEconomyProvider(), plugin)
        val title = message(if (changing) "ui.change_bid_header" else "ui.bid_prompt_header")
        val label = message(if (changing) "ui.enter_new_bid_amount" else "ui.enter_bid_amount")
        val details = buildList {
            error?.let { add("§c$it") }
            add("${message("ui.seller")}: ${auction.sellerName}")
            add("${message("ui.current_highest_bid")}: ${price(auction.currentPrice)}")
            if (changing) add("${message("ui.your_current_bid")}: ${price(auction.playerBidAmount ?: 0)}")
            if (auction.currentPrice < Long.MAX_VALUE) add("${message("ui.minimum_bid")}: ${price(auction.currentPrice + 1)}")
            auction.buyoutPrice?.let { add("${message("ui.buyout_price")}: ${price(it)}") }
            add(message("time.remaining", ItemUtils.formatTimeRemaining(auction.expiresAt, plugin.langManager, player)))
            add("${message("auction.bid_format_example")}: 1000, 1k, 1.5k, 1m")
        }.joinToString("\n")
        val submit: (String) -> Unit = submit@{ input ->
            if (!plugin.checkAuctionAccess(player)) return@submit
            val amount = ItemUtils.parseAmount(input.trim())
            when {
                amount == null || amount <= 0 -> open(player, plugin, auction, changing, input.take(32), message("auction.invalid_bid_format"))
                amount <= auction.currentPrice -> open(player, plugin, auction, changing, input.take(32),
                    message("auction.bid_too_low_formatted", price(if (auction.currentPrice == Long.MAX_VALUE) Long.MAX_VALUE else auction.currentPrice + 1)))
                else -> plugin.auctionManager.placeBid(player, auction.id, amount)
            }
        }
        val shown = showBedrock(player, plugin, "ui.bid_unavailable") {
            text(title, details, label, "1000, 1k, 1.5k", initial) { input -> schedule(player, plugin) { submit(input) } }
        }
        if (shown) return
        val serializer = LegacyComponentSerializer.legacySection()
        val bid = ActionButton.create(Component.text(message("ui.submit_bid")), null, 150,
            DialogAction.customClick({ response, audience ->
                if (audience is Player && audience.uniqueId == player.uniqueId) {
                    val input = response.getText("amount") ?: ""
                    schedule(player, plugin) { submit(input) }
                }
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build()))
        player.showDialog(Dialog.create { builder ->
            builder.empty().base(DialogBase.builder(Component.text(title)).pause(false)
                .body(listOf(DialogBody.plainMessage(serializer.deserialize(details), 350)))
                .inputs(listOf(DialogInput.text("amount", Component.text(label)).maxLength(32).initial(initial).width(300).build()))
                .build()).type(DialogType.multiAction(listOf(bid),
                    ActionButton.create(Component.text(message("ui.close")), null, 150, null), 1))
        })
    }
}
