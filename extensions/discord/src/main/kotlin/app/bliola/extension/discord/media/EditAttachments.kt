// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("EditAttachments")

package app.bliola.extension.discord.media

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.respond
import app.reseam.discord.phoenix.rest.CreateMessage
import app.reseam.discord.phoenix.rest.EditMessage
import app.reseam.discord.phoenix.rest.ListMessages
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

private val EDIT_MESSAGE_ROW = view { accessibilityId("message.actions.edit") }
internal val MESSAGE_BOX = view { accessibilityId("chat-input-container") }

// The message box's banner shows this cancel button both while editing and while replying.
private val BANNER_CANCEL = view { accessibilityId("composer.context.cancel") }
internal val SEND = view { accessibilityId("send") }
private val WAITING_FILE = view {
    within(MESSAGE_BOX)
    offers("remove")
}

// Read under the lock `Views.all` holds, since Discord's thread changes the box's text.
private val DRAFT = view {
    accessibilityId("composer")
    has({ node: View -> (node.prop("value") as? WireValue.Bytes)?.text?.isNotEmpty() == true }, true)
}
private val FAILED = """{"message":"Could not add the files to the edited message","code":0}""".toByteArray()

/**
 * Adds the files attached while editing a message to that message when the edit is saved.
 *
 * Discord keeps such files for the next message. Once the edit is saved, this presses Send for them and turns that
 * send into a PATCH of the edited message, so the upload keeps Discord's own progress and cancel.
 */
fun addAttachmentsWhenEditing(switch: Switch) {
    LongPressedMessage.ensureInstalled()
    switch.gated {
        Views.on(EDIT_MESSAGE_ROW, "press") { _, _ ->
            EditedMessage.onEditStart()
            true
        }
        Views.on(BANNER_CANCEL, "press") { _, _ ->
            EditedMessage.onCancel()
            true
        }
        Views.on(SEND, "press") { _, _ ->
            EditedMessage.onSend()
            true
        }
        Rest.on(CreateMessage) { request -> EditedMessage.passOn(request) }
    }
}

/** Follows one edit from Save to the PATCH that adds its files. */
internal object EditedMessage {
    // Discord holds at most this many files on one message.
    private const val MAX_FILES = 10
    private const val ARMED_FOR_MS = 120_000L
    private const val EDIT_END_POLL_MS = 100L
    private const val EDIT_END_POLLS = 30

    // [addTo] is null when the files don't fit on the edited message, so their send stays a new message.
    private class Armed(val addTo: String?, val at: Long)

    private val timer = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "bliola-edit-attachments").apply { isDaemon = true }
    }

    // The message whose Edit Message row was pressed, until its edit is saved or cancelled.
    @Volatile
    private var editing: String? = null

    @Volatile
    private var armed: Armed? = null

    internal var clock: () -> Long = System::currentTimeMillis

    internal var schedule: (delayMs: Long, task: () -> Unit) -> Unit = ::onTimer

    fun onEditStart() {
        editing = LongPressedMessage.id()
        armed = null
    }

    fun onCancel() {
        editing = null
        armed = null
    }

    /** Arms the edited message when Send saves an edit while files wait in the message box. */
    fun onSend() {
        val messageId = editing
        // Send without the banner, or Save itself, ends any edit, so a later reply's banner finds none.
        editing = null
        val waiting = Views.all(WAITING_FILE).size
        if (messageId == null || !bannerShown() || waiting == 0) return
        val onMessage = LongPressedMessage.attachmentCount(messageId) ?: 0
        val token = Armed(messageId.takeIf { onMessage + waiting <= MAX_FILES }, clock())
        armed = token
        sendFilesOnceEditEnds(token, EDIT_END_POLLS)
    }

    /** Takes over the send of the waiting files, and returns false when it does so the send never reaches Discord. */
    fun passOn(request: CreateMessage): Boolean {
        val target = armed ?: return true
        if (clock() - target.at > ARMED_FOR_MS) {
            disarm(target)
            return true
        }
        val send = request.request
        val body = runCatching { JSONObject(send.payload.decodeToString()) }.getOrNull() ?: return true
        val uploads = body.optJSONArray("attachments")
        // Only a plain send of files belongs to the edit; a reply carries a message reference.
        if (uploads == null || uploads.length() == 0 || body.optString("content").isNotEmpty() ||
            body.has("message_reference")
        ) return true
        disarm(target)
        val messageId = target.addTo ?: return true

        val channelId = request.channelId
        // Discord serves the single-message route to bots only, so the message is read with `around`.
        Rest.get(ListMessages, channelId, query = mapOf("around" to messageId, "limit" to "1"))
            .thenCompose { read ->
                val message = read.body.first { it.id == messageId }
                val attachments = JSONArray()
                message.attachments.forEach { attachments.put(JSONObject().put("id", it.id)) }
                for (i in 0 until uploads.length()) attachments.put(uploads.getJSONObject(i))
                Rest.send(EditMessage, EditMessage.Body(JSONObject().put("attachments", attachments)), channelId, messageId)
            }
            .whenComplete { edited, error ->
                if (error != null) {
                    send.respond(502, FAILED)
                } else {
                    // The send's nonce lets Discord swap its pending bubble for the edited message.
                    val message = edited.body.json
                    body.opt("nonce")?.let { message.put("nonce", it) }
                    // Discord never sees a response to this send, so its picked files are recorded here.
                    LongPressedMessage.recordSent(message)
                    send.respond(200, message.toString().toByteArray())
                }
            }
        return false
    }

    internal fun resetForTest() {
        editing = null
        armed = null
        clock = System::currentTimeMillis
        schedule = ::onTimer
    }

    private fun sendFilesOnceEditEnds(token: Armed, pollsLeft: Int) {
        schedule(EDIT_END_POLL_MS) {
            when {
                // A cancel, a new edit or another Save replaced this one.
                armed !== token -> Unit
                bannerShown() -> if (pollsLeft > 0) sendFilesOnceEditEnds(token, pollsLeft - 1) else disarm(token)
                // A draft back in the box would go out with the files, so they wait for the user instead.
                !hasWaitingFiles() || Views.all(DRAFT).isNotEmpty() -> disarm(token)
                else -> Views.all(SEND).firstOrNull()?.let { Views.send(it, "press", WireValue.Record()) } ?: disarm(token)
            }
        }
    }

    private fun disarm(token: Armed) {
        if (armed === token) armed = null
    }

    private fun onTimer(delayMs: Long, task: () -> Unit) {
        timer.schedule(task, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun bannerShown() = Views.all(BANNER_CANCEL).isNotEmpty()

    private fun hasWaitingFiles() = Views.all(WAITING_FILE).isNotEmpty()
}
