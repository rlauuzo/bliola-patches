// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.rest.CreateMessage
import app.reseam.discord.phoenix.rest.EditMessage
import app.reseam.discord.phoenix.rest.Rest
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

private const val MAX_MESSAGES = 2_000

/** Counts the files on each message Discord has loaded, so an edit knows whether more still fit. */
internal object AttachmentCounts {
    private val installed = AtomicBoolean()

    private val counts = object : LinkedHashMap<String, Int>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>) = size > MAX_MESSAGES
    }

    /** How many files [messageId] has, or null when Discord has not loaded it. */
    fun of(messageId: String): Int? = synchronized(counts) { counts[messageId] }

    fun ensureInstalled() {
        if (!installed.compareAndSet(false, true)) return
        Phoenix.ungated {
            // Covers created and updated messages and every loaded page of history, but not the user's own sends.
            Messages.edit { message -> record(message.json) }
            Rest.onResponse(EditMessage) { response -> record(response.body.json) }
            Rest.onResponse(CreateMessage) { response -> record(response.body.json) }
        }
    }

    fun record(json: JSONObject) {
        val id = json.optString("id").takeIf { it.isNotEmpty() } ?: return
        val attachments = json.optJSONArray("attachments") ?: return
        synchronized(counts) { counts[id] = attachments.length() }
    }

    internal fun resetForTest() = synchronized(counts) { counts.clear() }
}
