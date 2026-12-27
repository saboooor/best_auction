package com.hacklab.best_auction.commands

import com.hacklab.best_auction.Main
import com.hacklab.best_auction.data.AuctionCategory
import com.hacklab.best_auction.managers.CloudToken
import com.hacklab.best_auction.ui.AuctionUI
import com.hacklab.best_auction.utils.ItemUtils
import com.hacklab.best_auction.utils.formatQuote
import org.bukkit.Material
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.*
import kotlin.random.Random

class AuctionCommand(private val plugin: Main) : CommandExecutor, TabCompleter {

    private val balances = EconomyCommand(plugin, EconomyCommand.CommandType.BALANCE)
    private val payments = EconomyCommand(plugin, EconomyCommand.CommandType.PAY)

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        when (args.getOrNull(0)?.lowercase()) {
            "sell", "list" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                if (args.size < 2) {
                    plugin.langManager.sendErrorMessage(sender, "command.insufficient_args")
                    return true
                }
                
                val price = ItemUtils.parseAmount(args[1])
                if (price == null || price <= 0) {
                    plugin.langManager.sendErrorMessage(sender, "auction.invalid_price")
                    return true
                }
                
                if (price >= ItemUtils.MAX_AMOUNT) {
                    plugin.langManager.sendErrorMessage(sender, "auction.start_too_high", (ItemUtils.MAX_AMOUNT - 1).toString())
                    return true
                }
                val buyoutPrice = args.getOrNull(2)?.let { ItemUtils.parseAmount(it) }
                if (args.size > 2 && (buyoutPrice == null || buyoutPrice <= price)) {
                    plugin.langManager.sendErrorMessage(sender, "auction.invalid_buyout")
                    return true
                }
                
                plugin.auctionManager.listItem(sender, price, buyoutPrice)
            }
            
            "fee" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                val price = args.getOrNull(1)?.let(ItemUtils::parseAmount)
                if (price == null || price <= 0) {
                    plugin.langManager.sendErrorMessage(sender, "auction.invalid_price")
                    return true
                }
                val fee = plugin.auctionManager.quoteFee(sender, price) ?: return true
                plugin.langManager.sendInfoMessage(sender, "auction.fee_preview", plugin.formatQuote(fee))
            }

            "gui", "open", null -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                AuctionUI.openMainUI(sender, plugin)
            }
            
            "bid" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                if (args.size < 3) {
                    plugin.langManager.sendErrorMessage(sender, "command.insufficient_args")
                    return true
                }
                
                val itemId = args[1].toIntOrNull()
                val bidAmount = ItemUtils.parseAmount(args[2])
                
                if (itemId == null || bidAmount == null || bidAmount <= 0) {
                    plugin.langManager.sendErrorMessage(sender, "command.invalid_number")
                    return true
                }
                
                plugin.auctionManager.placeBid(sender, itemId, bidAmount)
            }
            
            "cancel" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                if (args.size < 2) {
                    plugin.langManager.sendErrorMessage(sender, "command.insufficient_args")
                    return true
                }
                
                val itemId = args[1].toIntOrNull()
                if (itemId == null) {
                    plugin.langManager.sendErrorMessage(sender, "command.invalid_item_id")
                    return true
                }
                
                plugin.auctionManager.cancelListing(sender, itemId)
            }
            
            "mail", "mailbox" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                if (args.size >= 3 && args[1].equals("collect", ignoreCase = true)) {
                    val mailId = args[2].toIntOrNull()
                    if (mailId != null) {
                        plugin.mailManager.collectMail(sender, mailId)
                    } else {
                        plugin.langManager.sendErrorMessage(sender, "command.invalid_item_id")
                    }
                } else {
                    plugin.mailManager.openMailBox(sender)
                }
            }
            
            "history" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                val page = if (args.size == 1) 1 else args[1].toIntOrNull()
                if (page == null || page <= 0 || args.size > 2) {
                    plugin.langManager.sendErrorMessage(sender, "history.usage")
                    return true
                }
                showAuctionHistory(plugin, sender, page)
            }

            "search" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                if (args.size < 2) {
                    plugin.langManager.sendErrorMessage(sender, "command.insufficient_args")
                    return true
                }
                
                val searchTerm = args.drop(1).joinToString(" ")
                AuctionUI.openSearchUI(sender, plugin, searchTerm)
            }
            
            "confirm" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                plugin.bidHandler.handleConfirmCommand(sender)
            }
            
            "cloud" -> {
                if (!sender.hasPermission("auction.admin")) {
                    sender.sendMessage(plugin.langManager.getMessage("command.no_permission"))
                    return true
                }
                
                when (args.getOrNull(1)?.lowercase()) {
                    "sync" -> {
                        val forceFullSync = args.getOrNull(2)?.lowercase() == "force"
                        if (forceFullSync) {
                            sender.sendMessage(plugin.langManager.getMessage("cloud.sync_starting_forced"))
                        } else {
                            sender.sendMessage(plugin.langManager.getMessage("cloud.sync_starting"))
                        }
                        
                        plugin.cloudEventManager.performManualSync(forceFullSync).whenComplete { result, error ->
                            if (!plugin.isEnabled) return@whenComplete
                            plugin.server.scheduler.runTask(plugin, Runnable {
                                if (sender is Player && !sender.isOnline) return@Runnable
                                val lang = plugin.langManager
                                if (result?.success == true) {
                                    sender.sendMessage(lang.getMessage("cloud.sync_completed", result.syncedAuctions, result.syncedBids))
                                } else {
                                    val reason: Any = result?.errorMessage ?: error?.message ?: lang.getMessage("general.unknown_error")
                                    sender.sendMessage(lang.getMessage("cloud.sync_failed", reason))
                                }
                            })
                        }
                    }
                    "status" -> {
                        sender.sendMessage(plugin.langManager.getMessage("cloud.status_header"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.status_enabled", plugin.cloudEventManager.isCloudEnabled()))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.status_token_valid", plugin.cloudEventManager.isTokenValid()))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.status_queue_size", plugin.cloudEventManager.getQueueSize()))
                    }
                    "validate" -> {
                        sender.sendMessage(plugin.langManager.getMessage("cloud.validating_token"))
                        plugin.cloudEventManager.validateForCommand { valid ->
                            if (sender is Player && !sender.isOnline) return@validateForCommand
                            if (valid) {
                                sender.sendMessage(plugin.langManager.getMessage("cloud.token_validation_success"))
                            } else {
                                sender.sendMessage(plugin.langManager.getMessage("cloud.token_validation_failed"))
                            }
                        }
                    }
                    "gettoken" -> {
                        sender.sendMessage(plugin.langManager.getMessage("cloud.token_url_header"))
                        sender.sendMessage("§b§nhttps://best-auction-cloud.masafumi-t.workers.dev/")
                        sender.sendMessage(plugin.langManager.getMessage("cloud.token_url_instruction"))
                    }
                    "dashboard" -> {
                        val baseUrl = plugin.config.getString("cloud.base_url", "")
                        if (baseUrl.isNullOrBlank()) {
                            sender.sendMessage(plugin.langManager.getMessage("cloud.dashboard_url_not_configured"))
                            return true
                        }
                        sender.sendMessage(plugin.langManager.getMessage("cloud.dashboard_header"))
                        sender.sendMessage("§b§n$baseUrl/dashboard")
                        sender.sendMessage(plugin.langManager.getMessage("cloud.dashboard_instruction"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.dashboard_server_id", plugin.config.getString("cloud.server_id", "default-server") ?: "default-server"))
                    }
                    "settoken" -> {
                        if (args.size < 3) {
                            sender.sendMessage(plugin.langManager.getMessage("cloud.settoken_usage"))
                            return true
                        }
                        val token = args[2]
                        CloudToken.save(plugin.config, token)
                        plugin.saveConfig()
                        sender.sendMessage(plugin.langManager.getMessage("cloud.token_set_validating"))
                        plugin.cloudEventManager.updateToken(token)
                        plugin.cloudEventManager.validateForCommand { valid ->
                            if (sender is Player && !sender.isOnline) return@validateForCommand
                            if (valid) {
                                sender.sendMessage(plugin.langManager.getMessage("cloud.token_set_success"))
                            } else {
                                sender.sendMessage(plugin.langManager.getMessage("cloud.token_set_failed"))
                            }
                        }
                    }
                    else -> {
                        sender.sendMessage(plugin.langManager.getMessage("cloud.commands_header"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.command_sync"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.command_status"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.command_validate"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.command_dashboard"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.command_gettoken"))
                        sender.sendMessage(plugin.langManager.getMessage("cloud.command_settoken"))
                    }
                }
            }
            
            "testdata" -> {
                if (sender !is Player) {
                    sender.sendMessage(plugin.langManager.getMessage("command.only_players"))
                    return true
                }
                
                // Check if debug commands are enabled
                if (!plugin.config.getBoolean("debug.enable_debug_commands", false)) {
                    plugin.langManager.sendErrorMessage(sender, "general.debug_commands_disabled")
                    return true
                }
                
                if (!sender.hasPermission("auction.admin")) {
                    plugin.langManager.sendErrorMessage(sender, "command.no_permission")
                    return true
                }
                
                val count = args.getOrNull(1)?.toIntOrNull() ?: 50
                generateTestData(sender, count)
            }
            
            "balance", "bal", "money" -> return balances.onCommand(sender, command, label, args.drop(1).toTypedArray())

            "pay", "send" -> return EconomyCommand(plugin, EconomyCommand.CommandType.PAY)
                .onCommand(sender, command, label, args.drop(1).toTypedArray())

            "eco", "economy" -> {
                if (!sender.hasPermission("auction.admin")) {
                    if (sender is Player) {
                        plugin.langManager.sendErrorMessage(sender, "command.no_permission")
                    } else {
                        sender.sendMessage(plugin.langManager.getMessage("command.no_permission"))
                    }
                    return true
                }

                val internalEconomy = plugin.getInternalEconomy()
                if (internalEconomy == null) {
                    if (sender is Player) {
                        plugin.langManager.sendErrorMessage(sender, "economy.internal_economy_only")
                    } else {
                        sender.sendMessage(plugin.langManager.getMessage("economy.internal_economy_only"))
                    }
                    return true
                }

                if (args.size < 4) {
                    if (sender is Player) {
                        sender.sendMessage(plugin.langManager.getMessage(sender, "economy.eco_usage"))
                    } else {
                        sender.sendMessage(plugin.langManager.getMessage("economy.eco_usage"))
                    }
                    return true
                }

                val action = args[1].lowercase()
                val targetName = args[2]
                val amount = ItemUtils.parseAmount(args[3])

                if (amount == null || amount <= 0) {
                    if (sender is Player) {
                        plugin.langManager.sendErrorMessage(sender, "economy.pay_invalid_amount")
                    } else {
                        sender.sendMessage(plugin.langManager.getMessage("economy.pay_invalid_amount"))
                    }
                    return true
                }

                val target = plugin.server.getOfflinePlayer(targetName)
                if (!target.hasPlayedBefore() && !target.isOnline) {
                    if (sender is Player) {
                        plugin.langManager.sendErrorMessage(sender, "general.player_not_found")
                    } else {
                        sender.sendMessage(plugin.langManager.getMessage("general.player_not_found"))
                    }
                    return true
                }

                val formattedAmount = internalEconomy.format(amount.toDouble())
                val displayName = target.name ?: targetName

                when (action) {
                    "give", "add" -> {
                        if (!internalEconomy.depositPlayer(target, amount.toDouble())) {
                            sender.sendMessage(plugin.langManager.getMessage("general.unknown_error"))
                            return true
                        }
                        val message = if (sender is Player) {
                            plugin.langManager.getMessage(sender, "economy.eco_give_success", displayName, formattedAmount)
                        } else {
                            plugin.langManager.getMessage("economy.eco_give_success", displayName, formattedAmount)
                        }
                        sender.sendMessage(message)
                    }
                    "take", "remove" -> {
                        if (!internalEconomy.withdrawPlayer(target, amount.toDouble())) {
                            if (sender is Player) {
                                plugin.langManager.sendErrorMessage(sender, "economy.eco_take_not_enough")
                            } else {
                                sender.sendMessage(plugin.langManager.getMessage("economy.eco_take_not_enough"))
                            }
                            return true
                        }
                        val message = if (sender is Player) {
                            plugin.langManager.getMessage(sender, "economy.eco_take_success", displayName, formattedAmount)
                        } else {
                            plugin.langManager.getMessage("economy.eco_take_success", displayName, formattedAmount)
                        }
                        sender.sendMessage(message)
                    }
                    "set" -> {
                        internalEconomy.setBalance(target, amount)
                        val message = if (sender is Player) {
                            plugin.langManager.getMessage(sender, "economy.eco_set_success", displayName, formattedAmount)
                        } else {
                            plugin.langManager.getMessage("economy.eco_set_success", displayName, formattedAmount)
                        }
                        sender.sendMessage(message)
                    }
                    else -> {
                        if (sender is Player) {
                            sender.sendMessage(plugin.langManager.getMessage(sender, "economy.eco_usage"))
                        } else {
                            sender.sendMessage(plugin.langManager.getMessage("economy.eco_usage"))
                        }
                    }
                }
            }

            else -> {
                if (sender !is Player) {
                    sendHelpMessageConsole(sender, label)
                } else {
                    sendHelpMessage(sender, label)
                }
            }
        }
        
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String>? {
        if (args.isEmpty()) return emptyList()
        if (args.size == 1) {
            val commands = mutableListOf("sell", "fee", "bid", "cancel", "search", "mail", "confirm", "help", "balance", "pay")
            if (sender.hasPermission("auction.admin")) {
                commands.add("cloud")
                commands.add("eco")
                if (plugin.config.getBoolean("debug.enable_debug_commands", false)) {
                    commands.add("testdata")
                }
            }
            if (sender is Player) commands.add("history")
            return commands.filter { it.startsWith(args[0].lowercase()) }
        }

        val subcommand = args[0].lowercase()
        when (subcommand) {
            "pay", "send" -> return payments.onTabComplete(sender, command, alias, args.drop(1).toTypedArray())
            "balance", "bal", "money" -> return balances.onTabComplete(sender, command, alias, args.drop(1).toTypedArray())
        }
        if (!sender.hasPermission("auction.admin")) return emptyList()
        if (subcommand == "cloud") {
            val choices = when {
                args.size == 2 -> listOf("sync", "status", "validate", "dashboard", "gettoken", "settoken")
                args.size == 3 && args[1].equals("sync", ignoreCase = true) -> listOf("force")
                else -> emptyList()
            }
            return choices.filter { it.startsWith(args.last(), ignoreCase = true) }
        }
        if (subcommand == "eco" || subcommand == "economy") {
            if (args.size == 2) {
                return listOf("give", "take", "set").filter { it.startsWith(args[1], ignoreCase = true) }
            }
            if (args.size == 3) {
                return plugin.server.onlinePlayers.map { it.name }.filter { it.startsWith(args[2], ignoreCase = true) }
            }
        }
        return emptyList()
    }

    private fun sendHelpMessage(player: Player, label: String) {
        plugin.langManager.sendInfoMessage(player, "command.help_header")
        player.sendMessage("§e/$label §7${plugin.langManager.getMessage(player, "command.help_gui")}")
        player.sendMessage("§e/$label sell <price> [buyout] §7${plugin.langManager.getMessage(player, "command.help_sell")}")
        player.sendMessage("§e/$label fee <price> §7${plugin.langManager.getMessage(player, "command.help_fee")}")
        player.sendMessage("§e/$label bid <id> <amount> §7${plugin.langManager.getMessage(player, "command.help_bid")}")
        player.sendMessage("§e/$label cancel <id> §7${plugin.langManager.getMessage(player, "command.help_cancel")}")
        player.sendMessage("§e/$label history [page] §7${plugin.langManager.getMessage(player, "command.help_history")}")
        player.sendMessage("§e/$label search <name> §7${plugin.langManager.getMessage(player, "command.help_search")}")
        player.sendMessage("§7  ${plugin.langManager.getMessage(player, "command.search_examples")}")
        player.sendMessage("§e/$label mail §7${plugin.langManager.getMessage(player, "command.help_mail")}")
        player.sendMessage("§e/$label confirm §7${plugin.langManager.getMessage(player, "command.help_confirm")}")
        player.sendMessage("§e/$label balance §7${plugin.langManager.getMessage(player, "economy.help_balance")}")
        player.sendMessage("§e/$label pay <player> <amount> §7${plugin.langManager.getMessage(player, "economy.help_pay")}")
        player.sendMessage("§e/$label help §7${plugin.langManager.getMessage(player, "command.help_help")}")
        if (player.hasPermission("auction.admin")) {
            player.sendMessage("§e/$label eco <give|take|set> <player> <amount> §7${plugin.langManager.getMessage(player, "economy.help_eco")}")
            player.sendMessage("§e/$label cloud §7- Cloud synchronization management")
            player.sendMessage("§e/$label testdata [count] §7- Generate test auction data")
        }
    }
    
    private fun sendHelpMessageConsole(sender: CommandSender, label: String) {
        sender.sendMessage("§6=== Best Auction Help (Console) ===")
        sender.sendMessage("§e/$label cloud §7- Cloud synchronization management")
        sender.sendMessage("§7  /$label cloud sync [force] - Synchronize auction data")
        sender.sendMessage("§7  /$label cloud status - Show cloud status")
        sender.sendMessage("§7  /$label cloud validate - Validate API token")
        sender.sendMessage("§7  /$label cloud gettoken - Get token URL")
        sender.sendMessage("§7  /$label cloud settoken <token> - Set API token")
        sender.sendMessage("§e/$label eco <give|take|set> <player> <amount> §7- Manage player balance (internal economy)")
        sender.sendMessage("§e/$label help §7- Show this help message")
        sender.sendMessage("§7Note: Most auction commands require a player and cannot be used from console.")
    }
    
    private fun generateTestData(player: Player, count: Int) {
        player.sendMessage("§aGenerating $count test auction items...")
        
        val testPlayers = listOf(
            "TestUser1", "TestUser2", "TestUser3", "DemoSeller", "AuctionBot",
            "MinecraftFan", "ItemCollector", "TradeMaster", "ShopKeeper", "CraftExpert"
        )
        
        val testMaterials = listOf(
            Material.DIAMOND_SWORD, Material.DIAMOND_PICKAXE, Material.DIAMOND_AXE,
            Material.IRON_SWORD, Material.IRON_PICKAXE, Material.GOLDEN_APPLE,
            Material.ENCHANTED_GOLDEN_APPLE, Material.NETHERITE_SWORD, Material.NETHERITE_PICKAXE,
            Material.EMERALD, Material.DIAMOND, Material.GOLD_INGOT,
            Material.ANCIENT_DEBRIS, Material.BEACON, Material.ELYTRA,
            Material.TOTEM_OF_UNDYING, Material.DRAGON_EGG, Material.NETHER_STAR,
            Material.SHULKER_BOX, Material.ENDER_CHEST, Material.CHEST,
            Material.CRAFTING_TABLE, Material.FURNACE, Material.BREWING_STAND,
            Material.ANVIL, Material.ENCHANTING_TABLE, Material.BOOKSHELF,
            Material.REDSTONE, Material.REDSTONE_TORCH, Material.PISTON,
            Material.STICKY_PISTON, Material.OBSERVER, Material.HOPPER,
            Material.DISPENSER, Material.DROPPER, Material.COMPARATOR,
            Material.REPEATER, Material.REDSTONE_LAMP, Material.TNT,
            Material.COAL, Material.IRON_INGOT, Material.COPPER_INGOT,
            Material.LAPIS_LAZULI, Material.QUARTZ, Material.AMETHYST_SHARD
        )
        
        repeat(count) {
            val material = testMaterials.random()
            val seller = testPlayers.random()
            val sellerUuid = UUID.nameUUIDFromBytes(seller.toByteArray())
            
            val itemStack = ItemStack(material, Random.nextInt(1, 5))
            val meta = itemStack.itemMeta!!
            
            // Add some variety to item names
            if (Random.nextBoolean()) {
                val adjectives = listOf("Legendary", "Rare", "Epic", "Magical", "Ancient", "Cursed", "Blessed")
                meta.setDisplayName("§6${adjectives.random()} ${material.name.replace("_", " ").lowercase().split(" ").joinToString(" ") { word -> word.replaceFirstChar(Char::uppercase) }}")
            }
            
            itemStack.itemMeta = meta
            
            val basePrice = when {
                material.name.contains("NETHERITE") -> Random.nextLong(5000, 20000)
                material.name.contains("DIAMOND") -> Random.nextLong(1000, 5000)
                material.name.contains("GOLD") -> Random.nextLong(500, 2000)
                material.name.contains("IRON") -> Random.nextLong(100, 1000)
                else -> Random.nextLong(10, 500)
            }
            
            val currentPrice = basePrice + Random.nextLong(0, basePrice / 2)
            val buyoutPrice = if (Random.nextBoolean()) currentPrice + Random.nextLong(currentPrice / 2, currentPrice * 2) else null
            
            val category = AuctionCategory.values().random()
            
            try {
                plugin.auctionManager.createAuctionItem(
                    sellerUuid = sellerUuid,
                    sellerName = seller,
                    itemStack = itemStack,
                    startingPrice = basePrice,
                    currentPrice = currentPrice,
                    buyoutPrice = buyoutPrice,
                    category = category.name
                )
            } catch (e: Exception) {
                plugin.logger.warning("Failed to create test auction item: ${e.message}")
            }
        }
        
        player.sendMessage("§aTest data generation completed! Generated $count auction items.")
        player.sendMessage("§7You can now test the pagination and bidding features.")
    }
}