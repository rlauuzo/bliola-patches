// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.discord.Message

private const val MAX_MESSAGES = 5000

private val readers = mutableListOf<(Message) -> Unit>()

/**
 * Runs [read] on each message that Discord sends, and on the copies that Phoenix saved of them, which are all it has of
 * the messages it draws first after a restart. Such a copy may be older than what Discord sent, so it is read only for a
 * message Discord has not sent. It reads only while [switch] is on, or always for null. Use [Messages.edit] to change messages.
 */
internal fun readMessages(switch: Switch?, read: (Message) -> Unit) {
    // phoenix-runtime parses a saved message again for each of its own readers, so all of these share one.
    if (readers.isEmpty()) Phoenix.ungated(::readForAll)
    readers += { message -> if (switch?.enabled != false) read(message) }
}

private fun readForAll() {
    val sent = latest<String, Unit>(MAX_MESSAGES)
    Messages.edit { message ->
        // An update may carry only what changed, and then the saved copy tells the rest.
        if (message.json.has("author")) sent[message.id] = Unit
        readers.forEach { it(message) }
    }
    Messages.onSaved { message -> if (message.id !in sent) readers.forEach { it(message) } }
}
