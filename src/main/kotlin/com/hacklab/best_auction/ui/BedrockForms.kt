package com.hacklab.best_auction.ui

import com.hacklab.best_auction.Main
import org.bukkit.entity.Player
import java.util.UUID
import java.util.function.Consumer
import java.util.logging.Logger

internal fun schedule(player: Player, plugin: Main, action: () -> Unit) {
    if (plugin.isEnabled) plugin.server.scheduler.runTask(plugin, Runnable {
        if (player.isOnline) action()
    })
}

/** Resolve optional classes once per Floodgate plugin class, without retaining old class loaders. */
private val forms = object : ClassValue<CumulusForms>() {
    override fun computeValue(type: Class<*>) = CumulusForms(type.classLoader)
}

internal fun showBedrock(
    player: Player, plugin: Main, fallback: String, build: CumulusForms.() -> Any
): Boolean {
    val floodgate = plugin.server.pluginManager.getPlugin("floodgate") ?: return false
    if (!floodgate.isEnabled) return false
    var detected = false
    try {
        val apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi", true, floodgate.javaClass.classLoader)
        val api = apiClass.getMethod("getInstance").invoke(null) ?: return false
        detected = apiClass.getMethod("isFloodgatePlayer", UUID::class.java)
            .invoke(api, player.uniqueId) == true
        if (!detected) return false
        val bridge = forms.get(floodgate.javaClass)
        val sent = apiClass.getMethod("sendForm", UUID::class.java, bridge.formBuilder)
            .invoke(api, player.uniqueId, bridge.build())
        if (sent == true) return true
    } catch (e: ReflectiveOperationException) {
        plugin.logger.warning("Floodgate form unavailable: ${e.message}")
    } catch (e: LinkageError) {
        plugin.logger.warning("Floodgate form unavailable: ${e.message}")
    }
    if (detected) plugin.langManager.sendErrorMessage(player, fallback)
    return detected
}

internal class CumulusForms(private val loader: ClassLoader) {
    private fun type(name: String) = Class.forName("org.geysermc.cumulus.$name", true, loader)
    private val string = String::class.java
    val formBuilder = type("form.util.FormBuilder")
    private val setTitle = formBuilder.getMethod("title", string)
    private val onValid = formBuilder.getMethod("validResultHandler", Consumer::class.java)
    private val simple by lazy { type("form.SimpleForm").getMethod("builder") }
    private val buttons by lazy { type("form.SimpleForm\$Builder") }
    private val content by lazy { buttons.getMethod("content", string) }
    private val textButton by lazy { buttons.getMethod("button", string) }
    private val imageType by lazy { type("util.FormImage\$Type") }
    private val path by lazy {
        imageType.enumConstants.firstOrNull { (it as Enum<*>).name == "PATH" }
            ?: throw NoSuchFieldException("FormImage.Type.PATH")
    }
    private val imageButton by lazy { buttons.getMethod("button", string, imageType, string) }
    private val selected by lazy { type("response.SimpleFormResponse").getMethod("clickedButtonId") }
    private val custom by lazy { type("form.CustomForm").getMethod("builder") }
    private val fields by lazy { type("form.CustomForm\$Builder") }
    private val label by lazy { fields.getMethod("label", string) }
    private val input by lazy { fields.getMethod("input", string, string, string) }
    private val value by lazy { type("response.CustomFormResponse").getMethod("asInput", Int::class.javaPrimitiveType) }

    private fun onResponse(builder: Any, callback: (Any) -> Unit) {
        onValid.invoke(builder, Consumer<Any> { response ->
            try {
                callback(response)
            } catch (e: ReflectiveOperationException) {
                Logger.getLogger("best_auction").warning("Invalid Bedrock form response: ${e.message}")
            }
        })
    }

    fun menu(title: String, body: String, options: List<Pair<String, String?>>, choose: (Int) -> Unit): Any {
        val builder = simple.invoke(null)
        setTitle.invoke(builder, title)
        content.invoke(builder, body)
        for ((text, icon) in options) {
            if (icon == null) textButton.invoke(builder, text)
            else imageButton.invoke(builder, text, path, icon)
        }
        val read = selected
        onResponse(builder) { response ->
            val index = read.invoke(response) as? Int ?: return@onResponse
            if (index in options.indices) choose(index)
        }
        return builder
    }

    fun text(title: String, details: String?, prompt: String, hint: String, initial: String, submit: (String) -> Unit): Any {
        val builder = custom.invoke(null)
        setTitle.invoke(builder, title)
        if (details != null) label.invoke(builder, details)
        input.invoke(builder, prompt, hint, initial)
        val read = value
        onResponse(builder) { response ->
            val result = read.invoke(response, if (details == null) 0 else 1) as? String ?: return@onResponse
            submit(result)
        }
        return builder
    }
}
