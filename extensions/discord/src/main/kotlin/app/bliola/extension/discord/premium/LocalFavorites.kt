// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("LocalFavorites")

package app.bliola.extension.discord.premium

import android.content.Context
import android.util.Log
import app.bliola.extension.discord.phoenix.sendToPhoenix
import app.bliola.extension.discord.settings.application
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.GatewayEvent
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.json.RawObject
import app.reseam.discord.phoenix.rest.GetUserSettingsProto
import app.reseam.discord.phoenix.rest.ModifyUserSettingsProto
import app.reseam.discord.phoenix.rest.Rest
import java.io.ByteArrayOutputStream
import kotlin.io.encoding.Base64
import org.json.JSONObject

// The type of the settings that hold the favorites. Discord keeps others, such as the favorite GIFs, under other types.
private const val PRELOADED = "1"

// The fields of those settings, a protobuf in base64. Favorites holds a map from each channel or category to its place in
// the list, and whether the list is shown.
private const val FAVORITES = 15
private const val CHANNELS = 1
private const val SHOWN = 3
private const val KEY = 1

private const val RETRY_NS = 30_000_000_000

private val UserSettingsProtoUpdate = GatewayEvent("USER_SETTINGS_PROTO_UPDATE", ::RawObject)

/**
 * Keeps the favorite channels you add on this phone. They are added to the settings that Discord sends and taken out of
 * those that Phoenix saves.
 */
fun localFavorites() {
    val preferences = application.getSharedPreferences("bliola-favorites", Context.MODE_PRIVATE)
    localFavorites { user ->
        PhoneFavorites(user, preferences.getStringSet(user, null).orEmpty()) { preferences.edit().putStringSet(user, it).apply() }
    }
}

internal fun localFavorites(now: () -> Long = System::nanoTime, open: (user: String) -> PhoneFavorites) {
    var favorites: PhoneFavorites? = null
    // When to ask for Discord's favorites, or null once asked.
    var askAt: Long? = null

    fun askDiscord() {
        val account = favorites?.takeUnless { it.knowsDiscord } ?: return
        if (now() < (askAt ?: return)) return
        askAt = null
        Rest.get(GetUserSettingsProto, PRELOADED).whenComplete { response, error ->
            if (favorites !== account) return@whenComplete
            if (error != null) {
                askAt = now() + RETRY_NS
                Log.w("Bliola", "cannot load Discord's favorite channels", error)
                return@whenComplete
            }
            response.body.json.edit("settings") { discord ->
                // Phoenix may lack the phone's favorites, as after a time without this patch. Its next save would then remove them.
                account.received(discord).also { if (it != discord) sendToPhoenix(UserSettingsProtoUpdate, settingsUpdate(it)) }
            }
        }
    }

    Gateway.edit(Ready) { ready ->
        val user = ready.json.optJSONObject("user")?.opt("id") as? String ?: return@edit
        val account = favorites?.takeIf { it.user == user } ?: open(user).also { favorites = it }
        // Discord leaves the settings out while Phoenix has them saved.
        ready.json.edit("user_settings_proto", account::received)
        askAt = now()
    }
    // Rest sends requests as the account of Discord's last API request, which is another one's just after a switch.
    Host.on(Networking.Request) { request ->
        if ("/api/" in request.url) askDiscord()
        true
    }
    Gateway.edit(UserSettingsProtoUpdate) { update ->
        val settings = update.json.optJSONObject("settings")
        if (settings?.optString("type") == PRELOADED) {
            settings.edit("proto") { favorites?.received(it, partial = update.json.optBoolean("partial")) ?: it }
        }
    }
    Rest.onResponse(GetUserSettingsProto) { request, response ->
        if (request.userSettingsProtoType == PRELOADED) response.body.json.edit("settings") { favorites?.received(it) ?: it }
    }
    Rest.onResponse(ModifyUserSettingsProto) { request, response ->
        if (request.userSettingsProtoType == PRELOADED) response.body.json.edit("settings") { favorites?.received(it) ?: it }
    }
    Rest.edit(ModifyUserSettingsProto) { request ->
        if (request.userSettingsProtoType == PRELOADED) request.body.json.edit("settings") { favorites?.sent(it) ?: it }
    }
}

private fun settingsUpdate(settings: String) =
    RawObject(JSONObject().put("settings", JSONObject().put("type", PRELOADED.toInt()).put("proto", settings)).put("partial", false))

// Settings that can't be read stay as they are, since a throw would undo the other features' edits.
private fun JSONObject.edit(name: String, edit: (String) -> String) {
    val settings = opt(name) as? String ?: return
    try {
        put(name, edit(settings))
    } catch (e: Exception) {
        Log.w("Bliola", "cannot read the favorite channels", e)
    }
}

/**
 * The favorite channels of account [user] that only this phone has. It starts with the [saved] ones and passes each change
 * to [save].
 *
 * Made after wispy's Local Favorites plugin for Sunbird.
 */
internal class PhoneFavorites(val user: String, saved: Set<String>, private val save: (Set<String>) -> Unit) {
    // Not saved, since Discord's favorites can change while this patch isn't installed. One of them taken for this phone's
    // would then be removed from Discord.
    private var onDiscord: Set<String>? = null

    // The map entry of each channel in base64, by the channel.
    private var onPhone = saved.associateBy { fields(Base64.decode(it)).single().key }
        set(value) {
            if (value == field) return
            field = value
            save(value.values.toSet())
        }

    /** Whether Discord's favorites were seen. Until then, a new favorite can't be told from one of Discord's. */
    val knowsDiscord @Synchronized get() = onDiscord != null

    /** The [settings] Discord sent, with this phone's favorites. [partial] ones hold only what changed. */
    @Synchronized
    fun received(settings: String, partial: Boolean = false): String {
        val all = fields(Base64.decode(settings))
        if (partial && all.none { it.number == FAVORITES }) return settings
        val favorites = all.favorites()
        val discord = favorites.channels().keys
        onDiscord = discord
        onPhone -= discord
        if (onPhone.isEmpty()) return settings
        val shown = if (favorites.any { it.number == SHOWN }) emptyList() else listOf(LIST_SHOWN)
        return all.withFavorites(favorites + onPhone.values.map { fields(Base64.decode(it)).single() } + shown)
    }

    /**
     * What Discord gets of the [settings] that Phoenix saves, which is all but this phone's favorites. While Discord has no
     * favorites of its own, it also doesn't get that the list is shown, or other devices would show an empty one.
     */
    @Synchronized
    fun sent(settings: String): String {
        val all = fields(Base64.decode(settings))
        if (all.none { it.number == FAVORITES }) return settings
        val favorites = all.favorites()
        val channels = favorites.channels()
        val before = onPhone
        // What Discord has changes only with its answer, since the save may fail.
        onDiscord?.let { onPhone = channels - it }
        if (before.isEmpty() && onPhone.isEmpty()) return settings
        val synced = favorites.filterNot { it.number == CHANNELS && it.key in onPhone }
        return all.withFavorites(if (synced.any { it.number == CHANNELS }) synced else synced.filterNot { it.number == SHOWN && it.value.isNotEmpty() })
    }
}

/** A field of a protobuf message. [bytes] is the whole field, and [value] what follows its tag and length. */
private class Field(val number: Int, val bytes: ByteArray, val value: ByteArray)

private fun fields(message: ByteArray): List<Field> = buildList {
    var at = 0
    fun varint(): Int {
        var value = 0L
        var shift = 0
        do {
            val byte = message[at++].toInt()
            value = value or ((byte and 0x7F).toLong() shl shift)
            shift += 7
        } while (byte and 0x80 != 0)
        return value.toInt()
    }
    while (at < message.size) {
        val start = at
        val tag = varint()
        var valueStart = at
        when (val type = tag and 7) {
            0 -> varint()
            1 -> at += 8
            2 -> {
                val length = varint()
                valueStart = at
                at += length
            }
            5 -> at += 4
            else -> error("unknown protobuf wire type $type")
        }
        add(Field(tag ushr 3, message.copyOfRange(start, at), message.copyOfRange(valueStart, at)))
    }
}

private fun messageField(number: Int, fields: List<Field>): Field {
    val value = fields.bytes()
    val bytes = ByteArrayOutputStream()
    for (part in listOf(number shl 3 or 2, value.size)) {
        var rest = part
        while (rest >= 0x80) {
            bytes.write(rest and 0x7F or 0x80)
            rest = rest ushr 7
        }
        bytes.write(rest)
    }
    bytes.write(value, 0, value.size)
    return Field(number, bytes.toByteArray(), value)
}

private fun List<Field>.bytes() = ByteArrayOutputStream().also { all -> forEach { all.write(it.bytes, 0, it.bytes.size) } }.toByteArray()

// A boolean in a message of its own, which is empty for false.
private val LIST_SHOWN = messageField(SHOWN, fields(byteArrayOf(8, 1)))

private fun List<Field>.favorites() = filter { it.number == FAVORITES }.flatMap { fields(it.value) }

private fun List<Field>.withFavorites(favorites: List<Field>) =
    Base64.encode((filterNot { it.number == FAVORITES } + messageField(FAVORITES, favorites)).bytes())

private fun List<Field>.channels() = filter { it.number == CHANNELS }.associate { it.key to Base64.encode(it.bytes) }

private val Field.key get() = Base64.encode(fields(value).first { it.number == KEY }.value)
