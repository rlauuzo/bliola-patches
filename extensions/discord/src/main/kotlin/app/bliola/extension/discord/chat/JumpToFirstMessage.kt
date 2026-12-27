// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("JumpToFirstMessage")

package app.bliola.extension.discord.chat

import android.util.Log
import app.bliola.extension.discord.layout.icon
import app.bliola.extension.discord.layout.iconUri
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.event.Link
import app.reseam.discord.phoenix.rest.GetChannel
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.ViewProps.FloatOrString
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.absolute
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.direction
import app.reseam.discord.phoenix.ui.gravity
import app.reseam.discord.phoenix.ui.height
import app.reseam.discord.phoenix.ui.justify
import app.reseam.discord.phoenix.ui.margin
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view

private const val FIRST_MESSAGE = "bliola.first-message"
private const val BUTTON_GAP = 8f
private val ARROW_DOWN = icon("ic_mana_arrow_large_down")
private val JUMP_TO_PRESENT = view { accessibilityId("floating-nav-slot"); contains(ARROW_DOWN) }
private val NAV_BUTTON = view { on("press"); within(JUMP_TO_PRESENT) }
private val FIRST_MESSAGE_BUTTON = view { accessibilityId(FIRST_MESSAGE) }

// Above Discord's Jump To Present, in the same slot, a copy that opens the channel's link to its own id. The id is
// older than every message in the channel, so Discord's own link handling loads the first messages.
fun jumpToFirstMessage(switch: Switch) {
    ChatChannel.follow()
    switch.gated {
        // The slot overlays the chat through a negative top margin, so growing it upward takes no room.
        Views.edit(JUMP_TO_PRESENT) {
            val buttonHeight = find(NAV_BUTTON)?.height as? FloatOrString.Float ?: return@edit
            val slot = buttonHeight.value * 2 + BUTTON_GAP
            margin = margin?.let { it.copy(top = -(slot + it.bottom)) }
            height = FloatOrString.Float(slot)
            direction = "column"
            justify = "end"
        }
        // A copy of the button goes with it when Phoenix takes the button away.
        Views.clone(view { on("press"); child(ARROW_DOWN); within(JUMP_TO_PRESENT) }) { button ->
            edit(button) {
                accessibilityId = FIRST_MESSAGE
                accessibilityLabel = "Jump to first message"
                absolute = true
                gravity = "top|start"
            }
            edit(IMAGE) { uri = iconUri("ic_mana_arrow_large_up") }
        }
        Views.on(FIRST_MESSAGE_BUTTON, "press") { button, _ ->
            ChatChannel.of(button)?.let(::openFirstMessage)
            false
        }
    }
}

// Asks Discord for the channel's server, since the server rail may show another one than the chat's. The user may have
// left the chat by the time it answers.
private fun openFirstMessage(channel: String) {
    Rest.get(GetChannel, channel).whenComplete { response, error ->
        if (error != null) {
            Log.w("Bliola", "cannot look up the server of a channel", error)
        } else if (Views.all(FIRST_MESSAGE_BUTTON).any { ChatChannel.of(it) == channel }) {
            val server = response.body.json.opt("guild_id") as? String ?: "@me"
            Host.send(Link(url = "https://discord.com/channels/$server/$channel/$channel", isColdStart = false))
        }
    }
}
