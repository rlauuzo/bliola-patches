// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("BlockedMessages")

package app.bliola.extension.discord.chat

import android.content.Context
import app.bliola.extension.discord.phoenix.onForgetViews
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.application
import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.discord.Message
import app.reseam.discord.phoenix.discord.RelationshipType
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.MessageCreate
import app.reseam.discord.phoenix.gateway.MessageUpdate
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.gateway.RelationshipAdd
import app.reseam.discord.phoenix.gateway.RelationshipRemove
import app.reseam.discord.phoenix.gateway.RelationshipUpdate
import app.reseam.discord.phoenix.rest.ListMessages
import app.reseam.discord.phoenix.rest.Logout1
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.background
import app.reseam.discord.phoenix.ui.view
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

private const val USERS = "users"
private const val MAX_MESSAGES = 1000

// Discord collapses a run of blocked messages to a row holding one pressable label, outside any message. A press opens
// the run and gives the row a background, and another press closes it.
private val RUN = view {
    on("press")
    childCount(1)
    child(TEXT)
    only()
    has({ it.messageRow }, null)
    within(MESSAGE_LIST)
}

// Hide blocked messages' switch. Show blocked messages yields to it.
@Volatile
private var hiding: Switch? = null

fun hideBlockedMessages(switch: Switch) {
    val preferences = application.getSharedPreferences("bliola-blocked", Context.MODE_PRIVATE)
    hideBlockedMessages(
        switch,
        saved = preferences.getStringSet(USERS, null).orEmpty(),
        save = { preferences.edit().putStringSet(USERS, it).apply() }
    )
}

/**
 * Takes the messages of blocked and ignored users out of what Phoenix gets. The first chat's messages come before the
 * gateway lists those users, so [save] keeps them for the next launch.
 */
internal fun hideBlockedMessages(switch: Switch, saved: Set<String>, save: (Set<String>) -> Unit) {
    hiding = switch
    BlockedUsers.restore(saved, save)
    BlockedUsers.follow()
    switch.gated {
        Messages.hide { (it is MessageCreate || it is MessageUpdate) && hides(it.json) }
        // Phoenix takes a page shorter than it asked for as the end of the channel, but counts the messages it can't read.
        // So one without an id replaces each hidden message. A page without any other message would still be the end, so
        // it stays as it is, and Discord collapses it.
        Rest.onResponse(ListMessages) { history ->
            if (!history.body.all { hides(it.json) }) history.body.replaceAll { if (hides(it.json)) Message(JSONObject()) else it }
        }
    }
}

/** Whether Hide blocked messages hides [message] now. */
internal fun hides(message: JSONObject) = hiding?.enabled == true && message.optJSONObject("author")?.optString("id").orEmpty() in BlockedUsers

// Discord keeps one run open at a time, so a second press would close the first, which may be scrolled out of view.
// Each chat gets one press, and none while a run is open.
fun showBlockedMessages(switch: Switch) {
    BlockedUsers.follow()
    // Phoenix draws every chat in the same list, so the messages in it tell which chat it is.
    val channels = Recent<String, String>(MAX_MESSAGES)
    Messages.edit { message ->
        val channel = message.json.opt("channel_id") as? String ?: return@edit
        if (channels.update(message.id) { channel }) Views.refresh()
    }
    switch.gated {
        var chat: String? = null
        var opened = false
        onForgetViews {
            chat = null
            opened = false
        }
        Views.edit(RUN) {
            if (hiding?.enabled == true || !BlockedUsers.any) return@edit
            val list = ancestors.first { it.kind == "list" }
            // A thread may show the message it started from, which belongs to another channel.
            val channel = list.findAll(MESSAGE_ROW).mapNotNull { row -> ChatRows.carriedId(row)?.let(channels::get) }.distinct().singleOrNull()
            if (channel != null && channel != chat) {
                // A chat first drawn from Discord's cache is known once its messages load.
                if (chat != null) opened = false
                chat = channel
            }
            if (opened) return@edit
            opened = true
            if (list.findAll(RUN).none { it.background != null }) Views.send(this, "press")
        }
    }
}

// Users the account blocked or ignored, followed while both switches are off too, so turning one on applies at once.
private object BlockedUsers {
    // Blocking and ignoring are separate facts of a relationship. A user is kept only while one of them is true.
    private class Facts(val blocked: Boolean, val ignored: Boolean)

    // Ready swaps in a whole new map, so a reader never sees it half filled.
    @Volatile
    private var users = ConcurrentHashMap<String, Facts>()
    private val following = AtomicBoolean()

    @Volatile
    private var save: (Set<String>) -> Unit = { }

    val any get() = users.isNotEmpty()

    operator fun contains(user: String) = users.containsKey(user)

    /** Starts from the [saved] users until Ready lists them, and passes each change to [save]. */
    fun restore(saved: Set<String>, save: (Set<String>) -> Unit) {
        saved.forEach { users.putIfAbsent(it, Facts(blocked = true, ignored = false)) }
        this.save = save
    }

    private fun changed() = save(users.keys.toSet())

    // A throw here would undo the other features' edits of the event, so every field is read as optional.
    fun follow() {
        if (!following.compareAndSet(false, true)) return
        Gateway.on(Ready) { ready ->
            ready.json.optJSONArray("relationships")?.let { relationships ->
                val known = ConcurrentHashMap<String, Facts>()
                relationships.objects().forEach { known.track(it) }
                val hadAny = any
                users = known
                changed()
                // Rows Discord drew before any block was known were left closed.
                if (!hadAny && any) Views.refresh()
            }
            true
        }
        Gateway.on(RelationshipAdd) { users.track(it.json); changed(); true }
        Gateway.on(RelationshipUpdate) { users.track(it.json); changed(); true }
        Gateway.on(RelationshipRemove) { relationship ->
            (relationship.json.opt("id") as? String)?.let(users::remove)
            changed()
            true
        }
        // A logout forgets the account's list.
        Rest.edit(Logout1) {
            users = ConcurrentHashMap()
            changed()
        }
    }

    // An update carries only the fields that changed, so each fact changes only when its field is present.
    private fun ConcurrentHashMap<String, Facts>.track(relationship: JSONObject) {
        val id = relationship.opt("id") as? String ?: return
        val type = (relationship.opt("type") as? Number)?.toLong()
        val ignored = relationship.opt("user_ignored") as? Boolean
        compute(id) { _, known ->
            Facts(
                blocked = type?.let { RelationshipType(it) == RelationshipType.BLOCKED } ?: known?.blocked ?: false,
                ignored = ignored ?: known?.ignored ?: false
            ).takeIf { it.blocked || it.ignored }
        }
    }
}
