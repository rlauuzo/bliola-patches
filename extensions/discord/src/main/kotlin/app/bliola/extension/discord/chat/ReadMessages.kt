// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.discord.Message

private const val MAX_MESSAGES = 5000

/**
 * Runs [read] on each message that Discord sends, and on the copies that Phoenix saved of them, which are all it has of
 * the messages it draws first after a restart. Such a copy may be older than what Discord sent, so it is read only for a
 * message Discord has not sent. Use [Messages.edit] to change messages.
 */
internal fun readMessages(read: (Message) -> Unit) {
    val sent = latest<String, Unit>(MAX_MESSAGES)
    Messages.edit { message ->
        // An update may carry only what changed, and then the saved copy tells the rest.
        if (message.json.has("author")) sent[message.id] = Unit
        read(message)
    }
    Messages.onSaved { message -> if (message.id !in sent) read(message) }
}
