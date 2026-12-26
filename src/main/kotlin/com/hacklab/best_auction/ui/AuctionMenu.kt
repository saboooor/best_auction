package com.hacklab.best_auction.ui

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.data.AuctionCategory
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.`object`.ObjectContents
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.time.Duration

/** One set of menu actions, rendered as a Paper dialog or an optional Floodgate form. */
object AuctionMenu {
    private enum class Icon(val sprite: String, val bedrockPath: String) {
        ALL("item/emerald", "textures/items/emerald"),
        BLOCKS("block/stone", "textures/blocks/stone"),
        FOOD("item/apple", "textures/items/apple"),
        EQUIPMENT("item/diamond_sword", "textures/items/diamond_sword"),
        ENCHANTMENTS("item/enchanted_book", "textures/items/book_enchanted"),
        OTHERS("item/lava_bucket", "textures/items/bucket_lava"),
        LISTINGS("item/paper", "textures/items/paper"),
        BIDS("item/gold_ingot", "textures/items/gold_ingot"),
        MAIL("item/book", "textures/items/book_normal"),
        SEARCH("item/spyglass", "textures/items/spyglass"),
        CLOSE("item/barrier", "textures/items/barrier")
    }

    private data class Entry(val label: String, val icon: Icon, val action: () -> Unit)

    private fun categoryIcon(category: AuctionCategory): Icon = when (category) {
        AuctionCategory.ALL -> Icon.ALL
        AuctionCategory.BLOCKS -> Icon.BLOCKS
        AuctionCategory.FOOD -> Icon.FOOD
        AuctionCategory.WEAPONS_EQUIPMENT -> Icon.EQUIPMENT
        AuctionCategory.ENCHANTMENTS -> Icon.ENCHANTMENTS
        AuctionCategory.OTHERS -> Icon.OTHERS
    }

    private fun buttonLabel(label: String, icon: Icon): Component {
        // Minecraft 1.21.11 moved item sprites to a separate atlas (same as Lumistones).
        val version = Bukkit.getMinecraftVersion().split(".").map { it.toIntOrNull() ?: 0 }
        val separateItems = version.getOrElse(0) { 1 } > 1 ||
            version.getOrElse(1) { 0 } > 21 ||
            (version.getOrElse(1) { 0 } == 21 && version.getOrElse(2) { 0 } >= 11)
        val atlas = if (icon.sprite.startsWith("item/") && separateItems) "minecraft:items" else "minecraft:blocks"
        return Component.`object`(ObjectContents.sprite(Key.key(atlas), Key.key("minecraft:${icon.sprite}")))
            .append(Component.text(" $label"))
    }

    fun open(player: Player, plugin: Main) {
        fun message(key: String) = plugin.langManager.getMessage(player, key)
        val activeListings = plugin.auctionManager.getActiveListings()
        val populatedCategories = activeListings.map { it.category }.toSet()
        val categories = AuctionCategory.values().filter { category ->
            if (category == AuctionCategory.ALL) activeListings.isNotEmpty()
            else AuctionCategory.categoryDbNames[category].orEmpty().any { it in populatedCategories }
        }.map { category ->
            Entry(AuctionUI.getCategoryDisplayName(category, plugin, player), categoryIcon(category)) {
                AuctionUI.openCategoryUI(player, plugin, category)
            }
        }
        val entries = categories.toMutableList()
        entries += Entry(message("ui.your_auctions"), Icon.LISTINGS) { AuctionUI().openMyListingsUI(player, plugin) }
        entries += Entry(message("ui.my_bids"), Icon.BIDS) { AuctionUI.openMyBidsUI(player, plugin) }
        entries += Entry(message("ui.mailbox"), Icon.MAIL) { plugin.mailManager.openMailBox(player) }
        entries += Entry(message("ui.search"), Icon.SEARCH) {
            showBedrockSearch(player, plugin)
        }
        val title = message("ui.auction_house")
        player.closeInventory()
        val shown = showBedrock(player, plugin, "ui.menu_unavailable") {
            val options = entries.map { it.label to it.icon.bedrockPath } + (message("ui.close") to Icon.CLOSE.bedrockPath)
            menu(title, "", options) { index -> entries.getOrNull(index)?.let { schedule(player, plugin, it.action) } }
        }
        if (shown) return
        fun spacer() = ActionButton.create(Component.text(" "), null, 1, null)
        fun button(entry: Entry): ActionButton {
            return ActionButton.create(buttonLabel(entry.label, entry.icon), null, 150,
                DialogAction.customClick({ view, audience ->
                    if (audience is Player && audience.uniqueId == player.uniqueId) {
                        if (entry.icon == Icon.SEARCH) {
                            val term = view.getText("search") ?: ""
                            schedule(player, plugin) { search(player, plugin, term) }
                        } else {
                            schedule(player, plugin, entry.action)
                        }
                    }
                }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(5)).build()))
        }
        val buttons = mutableListOf<ActionButton>()
        // Categories and personal actions share the native three-column grid.
        buttons += listOf(spacer(), button(entries.single { it.icon == Icon.SEARCH }), spacer())
        buttons += listOf(spacer(), spacer(), spacer())
        categories.chunked(3).forEach { row ->
            buttons += (0..2).map { index -> row.getOrNull(index)?.let { button(it) } ?: spacer() }
        }
        if (categories.isNotEmpty()) buttons += listOf(spacer(), spacer(), spacer())
        buttons += entries.filter { it.icon in setOf(Icon.LISTINGS, Icon.BIDS, Icon.MAIL) }.map { button(it) }
        player.showDialog(Dialog.create { builder ->
            builder.empty().base(DialogBase.builder(Component.text(title)).pause(false)
                .inputs(listOf(DialogInput.text("search", Component.text(message("ui.search")))
                    .maxLength(100).width(300).build())).build())
                .type(DialogType.multiAction(buttons, ActionButton.create(buttonLabel(message("ui.close"), Icon.CLOSE), null, 300, null), 3))
        })
    }

    private fun search(player: Player, plugin: Main, input: String) {
        val term = input.trim().take(100)
        if (term.isEmpty()) {
            open(player, plugin)
        } else {
            AuctionUI.openSearchUI(player, plugin, term)
        }
    }

    private fun showBedrockSearch(player: Player, plugin: Main) {
        val label = plugin.langManager.getMessage(player, "ui.search")
        showBedrock(player, plugin, "ui.menu_unavailable") {
            text(label, null, label, "", "") { term -> schedule(player, plugin) { search(player, plugin, term) } }
        }
    }
}
