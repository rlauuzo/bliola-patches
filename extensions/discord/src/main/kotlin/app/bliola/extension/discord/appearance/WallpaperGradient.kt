// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("WallpaperGradient")

package app.bliola.extension.discord.appearance

import app.bliola.extension.discord.phoenix.replacePayload
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.application
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Storage
import org.json.JSONArray
import org.json.JSONObject

private const val DEVICE_SETTINGS = "device_settings"
private const val LIGHT = 2

// The theme picked in Discord, then the two it switches between while it follows the phone's light and dark mode.
private val THEMES = listOf("local", "light_mode", "dark_mode")

/** Discord's settings as it last read them, without the gradient. */
@Volatile
private var saved: JSONObject? = null

fun wallpaperGradient(switch: Switch) {
    if (lacksWallpaperColors(switch)) return
    switch.gated {
        val colors = listOf(android.R.color.system_accent1_500, android.R.color.system_accent3_500)
        showGradient(colors.map { application.getColor(it) and 0xFFFFFF }, wallpaper)
    }
}

/** Has Discord read a custom theme of [colors] from its settings, and keeps that theme out of what it saves. */
internal fun showGradient(colors: List<Int>, wallpaper: Wallpaper?) {
    wallpaper?.keepTints(colors)
    fun gradient(light: Boolean) = JSONObject()
        // Discord ignores a theme whose colors are numbers.
        .put("colors", JSONArray(colors.map { "#%06x".format(it) }))
        .put("gradient_angle", 160)
        // How strongly the header and the bottom edge are colored, up to 100. On light, more than 0 makes their small
        // text hard to read. On dark, 0 leaves them almost black, and at 100 the message field no longer stands out.
        .put("base_mix", if (light) 0 else 70)
    Host.onReply(Storage.Get) { call, reply ->
        if (call.key != DEVICE_SETTINGS || reply.payload.isEmpty()) return@onReply
        val settings = reply.payload.decodeToString()
        saved = JSONObject(settings)
        val shown = JSONObject(settings)
        for (theme in THEMES) {
            val light = theme == "light_mode" || theme == "local" && shown.optInt("local_theme") == LIGHT
            shown.put("${theme}_custom", gradient(light)).put("${theme}_gradient", JSONObject.NULL)
        }
        replacePayload(shown.toString().toByteArray())
    }
    Host.edit(Storage.Set) { call ->
        val own = saved
        if (call.key != DEVICE_SETTINGS || own == null) return@edit
        val settings = JSONObject(call.payload.decodeToString())
        // Any other theme was picked since, even a custom one, as Discord can apply those from a message.
        val unchanged = THEMES.filter { settings.optJSONObject("${it}_custom").hasColors(colors) }.ifEmpty { return@edit }
        unchanged.flatMap { listOf("${it}_custom", "${it}_gradient") }.forEach { settings.put(it, own.opt(it)) }
        call.payload = settings.toString().toByteArray()
    }
}

// Discord reads a color with or without the #, so it can write either.
private fun JSONObject?.hasColors(colors: List<Int>): Boolean {
    val own = this?.optJSONArray("colors") ?: return false
    return List(own.length()) { own.getString(it).removePrefix("#").toIntOrNull(16) } == colors
}
