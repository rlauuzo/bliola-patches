// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("HiddenMessages")

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.discord.Message
import app.reseam.discord.phoenix.discord.MessageType
import app.reseam.discord.phoenix.gateway.MessageCreate
import app.reseam.discord.phoenix.gateway.MessageUpdate
import app.reseam.discord.phoenix.rest.ListMessages
import app.reseam.discord.phoenix.rest.Rest
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject

// Lines that only announce something. Those a user may act on or look for stay, such as calls, new threads, poll
// results, AutoMod alerts and reports, and so does the message a thread starts from, which is one of these types too.
private val ANNOUNCEMENTS = setOf(
    MessageType.RECIPIENT_ADD, MessageType.RECIPIENT_REMOVE, MessageType.CHANNEL_NAME_CHANGE, MessageType.CHANNEL_ICON_CHANGE,
    MessageType.CHANNEL_PINNED_MESSAGE, MessageType.USER_JOIN, MessageType.PREMIUM_GUILD_SUBSCRIPTION,
    MessageType.PREMIUM_GUILD_SUBSCRIPTION_TIER_1, MessageType.PREMIUM_GUILD_SUBSCRIPTION_TIER_2,
    MessageType.PREMIUM_GUILD_SUBSCRIPTION_TIER_3, MessageType.CHANNEL_FOLLOW_ADD, MessageType.GUILD_INVITE_REMINDER,
    MessageType.ROLE_SUBSCRIPTION_PURCHASE, MessageType.STAGE_START, MessageType.STAGE_END, MessageType.STAGE_SPEAKER,
    MessageType.STAGE_RAISE_HAND, MessageType.STAGE_TOPIC, MessageType.GUILD_APPLICATION_PREMIUM_SUBSCRIPTION,
    MessageType.GUILD_DEADCHAT_REVIVE_PROMPT, MessageType.GUILD_GAMING_STATS_PROMPT, MessageType.PURCHASE_NOTIFICATION,
    MessageType.GUILD_BOOST_UPSELL
)

private val rules = CopyOnWriteArrayList<(JSONObject) -> Boolean>()

fun hideSystemMessages(switch: Switch) =
    hideMessages(switch) { message -> (message.opt("type") as? Number)?.let { MessageType(it.toLong()) in ANNOUNCEMENTS } == true }

/** Takes the messages that match [rule] out of what Phoenix gets while [switch] is on. */
internal fun hideMessages(switch: Switch, rule: (JSONObject) -> Boolean) {
    rules += { switch.enabled && rule(it) }
    // Each switch that is on applies every rule, so a page that several rules leave nothing of stays as it is too.
    switch.gated {
        Messages.hide { (it is MessageCreate || it is MessageUpdate) && hides(it.json) }
        // Phoenix takes a page shorter than it asked for as the end of the channel, but counts the messages it can't read.
        // So one without an id replaces each hidden message. A page without any other message would still be the end, so
        // it stays as it is.
        Rest.onResponse(ListMessages) { history ->
            if (!history.body.all { hides(it.json) }) history.body.replaceAll { if (hides(it.json)) Message(JSONObject()) else it }
        }
    }
}

/** Whether a switch hides [message] now. */
internal fun hides(message: JSONObject) = rules.any { it(message) }
