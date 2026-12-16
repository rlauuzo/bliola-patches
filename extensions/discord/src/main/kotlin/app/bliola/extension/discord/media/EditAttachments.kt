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
private val MESSAGE_BOX = view { accessibilityId("chat-input-container") }
private val CANCEL_EDITING = view { accessibilityId("composer.context.cancel") }
private val COMPOSER = view { accessibilityId("composer") }
private val SEND = view { accessibilityId("send") }
private val FAILED = """{"message":"Could not add the files to the edited message","code":0}""".toByteArray()
private val WAITING_FILE = view {
    within(MESSAGE_BOX)
    has({ node: View -> node.uri?.startsWith("picked://") == true }, true)
}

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
            EditedMessage.editing = LongPressedMessage.id()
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
    private const val ARMED_FOR_MS = 120_000L
    private const val EDIT_END_POLL_MS = 100L
    private const val EDIT_END_POLLS = 30

    private class Armed(val messageId: String, val at: Long)

    private val timer = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "bliola-edit-attachments").apply { isDaemon = true }
    }

    /** The message whose Edit Message row was pressed last. */
    @Volatile
    var editing: String? = null

    @Volatile
    private var armed: Armed? = null

    internal var clock: () -> Long = System::currentTimeMillis

    internal var schedule: (delayMs: Long, task: () -> Unit) -> Unit = ::onTimer

    /** Arms the edited message when Send saves an edit while files wait in the message box. */
    fun onSend() {
        val messageId = editing ?: return
        if (!isEditing() || !hasWaitingFiles()) return
        armed = Armed(messageId, clock())
        sendFilesOnceEditEnds(EDIT_END_POLLS)
    }

    /** Takes over the send of the waiting files, and returns false when it does so the send never reaches Discord. */
    fun passOn(request: CreateMessage): Boolean {
        val target = armed ?: return true
        if (clock() - target.at > ARMED_FOR_MS) {
            armed = null
            return true
        }
        val send = request.request
        val body = runCatching { JSONObject(send.payload.decodeToString()) }.getOrNull() ?: return true
        val uploads = body.optJSONArray("attachments")
        if (uploads == null || uploads.length() == 0 || body.optString("content").isNotEmpty()) return true
        armed = null

        val channelId = request.channelId
        // Discord serves the single-message route to bots only, so the message is read with `around`.
        Rest.get(ListMessages, channelId, query = mapOf("around" to target.messageId, "limit" to "1"))
            .thenCompose { read ->
                val message = read.body.first { it.id == target.messageId }
                val attachments = JSONArray()
                message.attachments.forEach { attachments.put(JSONObject().put("id", it.id)) }
                for (i in 0 until uploads.length()) attachments.put(uploads.getJSONObject(i))
                Rest.send(EditMessage, EditMessage.Body(JSONObject().put("attachments", attachments)), channelId, target.messageId)
            }
            .whenComplete { edited, error ->
                if (error != null) {
                    send.respond(502, FAILED)
                } else {
                    // The send's nonce lets Discord swap its pending bubble for the edited message.
                    val message = edited.body.json
                    body.opt("nonce")?.let { message.put("nonce", it) }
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

    private fun sendFilesOnceEditEnds(pollsLeft: Int) {
        schedule(EDIT_END_POLL_MS) {
            when {
                isEditing() -> if (pollsLeft > 0) sendFilesOnceEditEnds(pollsLeft - 1) else armed = null
                // A draft back in the message box would go out with the files, so they wait for the user instead.
                composerText().isNotEmpty() -> armed = null
                else -> Views.all(SEND).firstOrNull()?.let { Views.send(it, "press", WireValue.Record()) }
            }
        }
    }

    private fun onTimer(delayMs: Long, task: () -> Unit) {
        timer.schedule(task, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun isEditing() = Views.all(CANCEL_EDITING).isNotEmpty()

    private fun hasWaitingFiles() = Views.all(WAITING_FILE).isNotEmpty()

    private fun composerText(): String =
        (Views.all(COMPOSER).firstOrNull()?.props?.get("value") as? WireValue.Bytes)?.text.orEmpty()
}
