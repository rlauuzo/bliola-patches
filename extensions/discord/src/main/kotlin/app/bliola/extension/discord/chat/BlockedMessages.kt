// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("BlockedMessages")

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.discord.RelationshipType
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.gateway.RelationshipAdd
import app.reseam.discord.phoenix.gateway.RelationshipRemove
import app.reseam.discord.phoenix.gateway.RelationshipUpdate
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.view
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

// Discord collapses a run of blocked messages to a row holding one pressable label, outside any message, until its
// own press opens it.
private val COLLAPSED = view {
    on("press")
    childCount(1)
    child(TEXT)
    only()
    has({ row -> row.ancestors.any { it.accessibilityId == "message-row" } }, false)
    within(MESSAGE_LIST)
}

// Hide blocked messages' switch. Show blocked messages yields to it, as hidden messages leave no row to open.
@Volatile
private var hiding: Switch? = null

fun hideBlockedMessages(switch: Switch) {
    hiding = switch
    BlockedUsers.follow()
    switch.gated { Messages.hide { it.author.id in BlockedUsers } }
}

fun showBlockedMessages(switch: Switch) {
    BlockedUsers.follow()
    switch.gated {
        val opened = ConcurrentHashMap.newKeySet<Int>()
        Views.edit(COLLAPSED) {
            if (hiding?.enabled != true && BlockedUsers.any && opened.add(id)) Views.send(this, "press")
        }
    }
}

// Users the account blocked or ignored, followed while both switches are off too, so turning one on applies at once.
private object BlockedUsers {
    private val users = ConcurrentHashMap.newKeySet<String>()
    private val following = AtomicBoolean()

    val any get() = users.isNotEmpty()

    operator fun contains(user: String) = user in users

    // A throw here would undo the other features' edits of the event, so every field is read as optional.
    fun follow() {
        if (!following.compareAndSet(false, true)) return
        Gateway.on(Ready) { ready ->
            ready.json.optJSONArray("relationships")?.let { relationships ->
                users.clear()
                (0 until relationships.length()).mapNotNull(relationships::optJSONObject).forEach(::track)
            }
            true
        }
        Gateway.on(RelationshipAdd) { track(it.json); true }
        Gateway.on(RelationshipUpdate) { track(it.json); true }
        Gateway.on(RelationshipRemove) { relationship ->
            (relationship.json.opt("id") as? String)?.let(users::remove)
            true
        }
    }

    // A relationship without a type says nothing about blocking.
    private fun track(relationship: JSONObject) {
        val id = relationship.opt("id") as? String ?: return
        val type = (relationship.opt("type") as? Number)?.toLong() ?: return
        val blocked = RelationshipType(type) == RelationshipType.BLOCKED || relationship.optBoolean("user_ignored")
        if (blocked) users += id else users -= id
    }
}
