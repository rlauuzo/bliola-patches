// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import android.util.Log
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.GatewayEvent
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.json.RawObject
import app.reseam.discord.phoenix.rest.GetUserSettingsProto
import app.reseam.discord.phoenix.rest.ModifyUserSettingsProto
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.Views
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import kotlin.io.encoding.Base64
import org.json.JSONObject

// Discord's frecency settings, by their type in its API, and the fields of them read or written here:
// FrecencyUserSettings { versions = 1 { data_version = 3 }, favorite_gifs = 2 { map<string, FavoriteGIF> gifs = 1 } }
// FavoriteGIF { format = 1, src = 2, width = 3, height = 4, order = 5 }
private const val FRECENCY = 2
private const val VERSIONS = 1
private const val DATA_VERSION = 3
private const val FAVORITE_GIFS = 2
private const val GIFS = 1
private const val KEY = 1
private const val VALUE = 2
private const val FORMAT = 1
private const val SRC = 2
private const val WIDTH = 3
private const val HEIGHT = 4
private const val ORDER = 5

private const val RELOAD_NS = 30_000_000_000L
private const val SAVE_ATTEMPTS = 3

private val UserSettingsProtoUpdate = GatewayEvent("USER_SETTINGS_PROTO_UPDATE", ::RawObject)

internal enum class GifFormat(val value: Long) { IMAGE(1), VIDEO(2) }

/** An image or video to favorite: [key] is its [favoriteKey], and [src] the URL the GIF picker shows it from. */
internal class FavoriteGif(val key: String, val src: String, val format: GifFormat, val width: Int, val height: Int)

private val DISCORD_MEDIA = Regex("""https://(cdn\.discordapp\.com|media\.discordapp\.net|images-ext-\d+\.discordapp\.net)(/[^?#]*).*""")

/**
 * What names the media at [url] among the favorites, and what Discord sends when the favorite is picked. Discord signs
 * attachment links anew every day and resizes media by its query, so its own links lose theirs, as Discord's lookup of
 * a favorite attachment does.
 */
internal fun favoriteKey(url: String): String {
    val (host, path) = DISCORD_MEDIA.matchEntire(url)?.destructured ?: return url
    val attachment = path.startsWith("/attachments/") || path.startsWith("/ephemeral-attachments/")
    return "https://${if (attachment) "cdn.discordapp.com" else host}$path"
}

/** A field of the favorites, with its [favoriteKey] and order when it is a favorite. */
private class FavoritesField(val wire: ProtoField) {
    private val entry = if (wire.number == GIFS) protoFields(wire.payload) else null
    val key = entry?.let { favoriteKey(it.last(KEY)?.payload?.decodeToString().orEmpty()) }
    val order = entry?.last(VALUE)?.let { protoFields(it.payload).last(ORDER) }?.varint ?: 0
}

/** The GIF favorites in Discord's base64 frecency settings. Throws when the settings cannot be read to their end. */
internal class FrecencySettings(settings: String) {
    private val fields = protoFields(Base64.decode(settings))

    // A field sent in parts reads as one message, its parts in a row.
    private val favorites = fields.filter { it.number == FAVORITE_GIFS }.takeIf { it.isNotEmpty() }
        ?.let { parts -> protoFields(parts.map { it.payload }.joined()).map(::FavoritesField) }

    /** The [favoriteKey] of each favorite, or null when these settings leave the favorites out. */
    val favoriteKeys: Set<String>? = favorites?.mapNotNullTo(HashSet()) { it.key }

    /** Counts the changes of these settings, and is 0 when the server sent none. */
    val dataVersion: Long = fields.last(VERSIONS)?.let { protoFields(it.payload).last(DATA_VERSION) }?.varint ?: 0

    /**
     * The settings that make [gif] a [favorite] or not, or null when it already is as asked. They hold the favorites
     * alone, since the server keeps each top-level field it isn't sent, and all of them, since it replaces the field.
     */
    fun with(gif: FavoriteGif, favorite: Boolean): String? {
        if (gif.key in favoriteKeys.orEmpty() == favorite) return null
        val kept = favorites.orEmpty().filter { it.key != gif.key }
        val added = if (favorite) entry(gif, order = kept.maxOfOrNull { it.order + 1 } ?: 1) else byteArrayOf()
        return Base64.encode(payloadField(FAVORITE_GIFS, kept.map { it.wire.bytes }.joined() + added))
    }

    private fun entry(gif: FavoriteGif, order: Long): ByteArray {
        val value = varintField(FORMAT, gif.format.value) + payloadField(SRC, gif.src.encodeToByteArray()) +
            varintField(WIDTH, gif.width.toLong()) + varintField(HEIGHT, gif.height.toLong()) + varintField(ORDER, order)
        return payloadField(GIFS, payloadField(KEY, gif.key.encodeToByteArray()) + payloadField(VALUE, value))
    }
}

private fun List<ProtoField>.last(number: Int) = lastOrNull { it.number == number }

private fun List<ByteArray>.joined(): ByteArray = ByteArrayOutputStream().also { all -> forEach { all.write(it) } }.toByteArray()

/**
 * The GIF favorites of the signed-in account. Call [follow] once, outside the feature's gate, so they stay current
 * while the switch is off. What is kept here only draws the star: each change is made to settings loaded for it.
 */
internal object FavoriteGifs {
    // One per sign-in, so an answer for the last account never shows or changes the next one's favorites.
    private class Session {
        @Volatile var keys: Set<String>? = null

        /** When the load that is under way or failed last began. */
        @Volatile var triedAt: Long? = null
        var saves: CompletableFuture<*> = CompletableFuture.completedFuture(null)
    }

    @Volatile private var session = Session()

    fun follow() = Phoenix.ungated {
        Gateway.on(Ready) {
            session = Session()
            true
        }
        Gateway.on(UserSettingsProtoUpdate) { update ->
            update.json.optJSONObject("settings")?.let { follow(it, partial = update.json.optBoolean("partial")) }
            true
        }
    }

    // Before the first load there is nothing to keep current. An update that cannot be read brings a load, which logs
    // what is wrong.
    private fun follow(settings: JSONObject, partial: Boolean) {
        val session = session
        if (session.keys == null || settings.optInt("type") != FRECENCY) return
        runCatching { decode(session, settings.optString("proto")) }
            .onSuccess { sent -> if (!partial || sent.favoriteKeys != null) show(session, sent.favoriteKeys.orEmpty()) }
    }

    /** Whether [key] is a favorite, or null until the favorites are in, which draws the views again. */
    fun contains(key: String): Boolean? {
        val session = session
        return session.keys?.contains(key) ?: null.also { load(session) }
    }

    // A failed load is tried again after a while, not at every draw.
    @Synchronized
    private fun load(session: Session) {
        val now = System.nanoTime()
        if (session.triedAt?.let { now - it < RELOAD_NS } == true) return
        session.triedAt = now
        read(session).whenComplete { _, error ->
            if (error == null) session.triedAt = null else Log.w("Bliola", "favorite media: cannot load the favorites", error)
        }
    }

    /** Makes [gif] a [favorite] or not. Changes are saved one after another, each on top of the last. */
    @Synchronized
    fun set(gif: FavoriteGif, favorite: Boolean) {
        val session = session
        session.saves = session.saves.handle { _, _ -> }.thenCompose { save(session, gif, favorite, SAVE_ATTEMPTS) }
            .whenComplete { _, error -> if (error != null) Log.w("Bliola", "favorite media: cannot save the favorites", error) }
    }

    private fun save(session: Session, gif: FavoriteGif, favorite: Boolean, attempts: Int): CompletableFuture<Unit> =
        read(session).thenCompose { current ->
            check(session === this.session) { "another session started" }
            // A version other than 0 proves these are the account's settings, and the server checks it against them.
            check(current.dataVersion != 0L) { "the settings have no version" }
            val body = ModifyUserSettingsProto.Body()
            body.settings = current.with(gif, favorite) ?: return@thenCompose CompletableFuture.completedFuture(Unit)
            body.requiredDataVersion = current.dataVersion
            Rest.send(ModifyUserSettingsProto, body, "$FRECENCY").thenCompose { response ->
                // The server discards a change of settings that changed since they were read.
                if (response.body.json.optBoolean("out_of_date")) {
                    check(attempts > 1) { "the settings keep changing" }
                    save(session, gif, favorite, attempts - 1)
                } else {
                    session.keys?.let { show(session, if (favorite) it + gif.key else it - gif.key) }
                    CompletableFuture.completedFuture(Unit)
                }
            }
        }

    private fun read(session: Session): CompletableFuture<FrecencySettings> =
        Rest.get(GetUserSettingsProto, "$FRECENCY").thenApply { response ->
            decode(session, response.body.settings).also { show(session, it.favoriteKeys.orEmpty()) }
        }

    // Settings that cannot be read take the star away, until a later load reads them.
    private fun decode(session: Session, settings: String): FrecencySettings =
        runCatching { FrecencySettings(settings) }.onFailure { show(session, null) }.getOrThrow()

    private fun show(session: Session, keys: Set<String>?) {
        if (session.keys == keys) return
        session.keys = keys
        Views.refresh()
    }
}
