// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("ColoredNames")

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.opaque
import app.reseam.discord.phoenix.ui.KeyedIds
import app.reseam.discord.phoenix.ui.ViewProps
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.color
import app.reseam.discord.phoenix.ui.spans

// Phoenix wraps a mention's name in bidi isolates.
private val ISOLATES = charArrayOf('\u2068', '\u2069')

private val MESSAGE_TEXT = KeyedIds("message.content:").part(TEXT)
private val VOICE_USER_NAME = KeyedIds("voice-user-").firstPart(TEXT)

// Mentions and names in voice channels take the member's role color in the open server, as Discord gives authors and
// member lists. The members are followed while the switch is off too, so turning it on applies at once.
fun coloredNames(switch: Switch) {
    Members.follow()
    switch.gated {
        Views.edit(VOICE_USER_NAME) { user -> colorOf(user)?.let { color = opaque(it) } }
        Views.edit(MESSAGE_TEXT) { message ->
            val mentions = Members.usersOf(message)?.mentions?.takeIf { it.isNotEmpty() } ?: return@edit
            val spans = spans ?: return@edit
            var colored = false
            for (span in spans) {
                val color = span.mentioned(mentions)?.let(::colorOf) ?: continue
                span.color = opaque(color).toDouble()
                colored = true
            }
            if (colored) this.spans = spans
        }
    }
}

// A mention shows the member's server nickname, else the user's display name or username.
private fun ViewProps.Span.mentioned(mentions: List<Mention>): String? {
    val name = text?.trim(*ISOLATES)?.removePrefix("@") ?: return null
    val server = OpenServer.id ?: return null
    return mentions.firstOrNull { name == Members.memberOf(server, it.id)?.nick || name == it.globalName || name == it.username }?.id
}

private fun colorOf(user: String) = Members.inOpenServer(user)?.let { (roles, member) -> roles.color(member.roles) }
