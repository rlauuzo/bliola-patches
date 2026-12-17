// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("EditAttachments")

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.SameFrame
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Clipboard
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.respond
import app.reseam.discord.phoenix.rest.CreateMessage
import app.reseam.discord.phoenix.rest.EditMessage
import app.reseam.discord.phoenix.rest.ListMessages
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.hidden
import app.reseam.discord.phoenix.ui.view
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

private val EDIT_MESSAGE_ROW = view { accessibilityId("message.actions.edit") }
private val COPY_LINK_ROW = view { accessibilityId("message.actions.copy_link") }

// Discord confirms a copied link with a banner, also when the copy never reached the clipboard. It draws a banner in
// an overlay that ignores `hidden`, so the patch hides what the banner holds.
private val BANNER_CONTENT = view { has({ node: View -> node.parent?.kind }, "banner") }

// Copy Message Link copies https://discord.com/channels/<server or @me>/<channel>/<message>.
private val MESSAGE_LINK = Regex("""/channels/[^/]+/(\d+)/(\d+)$""")
private val MESSAGE_BOX = view { accessibilityId("chat-input-container") }

// The message box's banner shows this cancel button both while editing and while replying.
private val BANNER_CANCEL = view { accessibilityId("composer.context.cancel") }
private val SEND = view { accessibilityId("send") }

// While the photo grid is open, Discord draws the message box's Send as this view.
private val GRID_SEND = view { accessibilityId("mk-send-fab") }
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
 *
 * The message action sheet doesn't say which message it is for, so an Edit Message tap also presses Copy Message Link,
 * and the link Discord copies names the message. That link never reaches the clipboard.
 */
fun addAttachmentsWhenEditing(switch: Switch) {
    switch.gated {
        Views.on(EDIT_MESSAGE_ROW, "press") { edit, _ ->
            EditedMessage.onEditStart(edit)
            true
        }
        Host.on(Clipboard.SetString) { copy -> EditedMessage.onCopied(copy.payload.decodeToString()) }
        Views.edit(BANNER_CONTENT) { if (EditedMessage.hidesBanner(parent!!.id)) hidden = true }
        Views.on(BANNER_CANCEL, "press") { _, _ ->
            EditedMessage.onCancel()
            true
        }
        Views.on(SEND, "press") { _, _ ->
            EditedMessage.onSend()
            true
        }
        Views.on(GRID_SEND, "press") { _, _ ->
            EditedMessage.onGridSend()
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

    // Discord copies the link and shows its banner within milliseconds of the press.
    private const val COPY_WITHIN_MS = 1_000L

    // Discord shows the banner for about 3 s, then redraws it once to dismiss it.
    private const val BANNER_SHOWS_MS = 10_000L

    // The message a copied link names.
    private data class Edited(val channelId: String, val messageId: String)

    private class Armed(val edit: Edited, val at: Long)

    private val timer = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "bliola-edit-attachments").apply { isDaemon = true }
    }

    // The message of the last Edit Message tap, from its copied link, until its edit is saved or cancelled.
    @Volatile
    private var editing: Edited? = null

    // When the patch pressed Copy Message Link for an Edit Message tap, until Discord copies the link.
    @Volatile
    private var copyPressedAt: Long? = null

    @Volatile
    private var copiedBanner: Int? = null

    // Node ids start over when Discord re-creates its guest, so the copied banner's id is only its own this long.
    @Volatile
    private var copiedBannerUntil = 0L

    // Until when the banner for the patch's copy is due, or null when no copy is waiting for one.
    @Volatile
    private var bannerDueUntil: Long? = null

    // The timer thread clears it while Discord's thread may arm a newer edit.
    private val armed = AtomicReference<Armed?>()

    internal var clock: () -> Long = System::currentTimeMillis

    internal var schedule: (delayMs: Long, task: () -> Unit) -> Unit = ::onTimer

    /** Presses Copy Message Link along with [edit], the Edit Message row, in the same frame so the sheet is still open. */
    fun onEditStart(edit: View) {
        editing = null
        armed.set(null)
        val copyLink = Views.all(COPY_LINK_ROW).firstOrNull() ?: return
        SameFrame.alsoSend(edit, copyLink)
        copyPressedAt = clock()
    }

    /** Takes the edited message from the link Discord copies, and returns false when the link stays off the clipboard. */
    fun onCopied(text: String): Boolean {
        val pressedAt = copyPressedAt ?: return true
        copyPressedAt = null
        val link = MESSAGE_LINK.find(text)
        if (link == null || clock() - pressedAt > COPY_WITHIN_MS) return true
        val (channelId, messageId) = link.destructured
        editing = Edited(channelId, messageId)
        copiedBanner = null
        bannerDueUntil = clock() + COPY_WITHIN_MS
        return false
    }

    /** Whether the banner [node] is the one Discord shows for the link the patch copied. */
    fun hidesBanner(node: Int): Boolean {
        if (node == copiedBanner && clock() <= copiedBannerUntil) return true
        val due = bannerDueUntil ?: return false
        if (clock() > due) return false
        copiedBanner = node
        copiedBannerUntil = clock() + BANNER_SHOWS_MS
        bannerDueUntil = null
        return true
    }

    fun onCancel() {
        editing = null
        armed.set(null)
    }

    /** Arms the edited message when Send saves an edit while files wait in the message box. */
    fun onSend() {
        val edit = editing
        // Save ends the edit, so a later reply's banner finds none. Send without the banner posts a new message of the
        // user's, which ends any edit too and which no earlier edit may take over.
        editing = null
        if (!bannerShown()) {
            armed.set(null)
            return
        }
        if (edit == null || !hasWaitingFiles()) return
        val token = Armed(edit, clock())
        armed.set(token)
        sendFilesOnceEditEnds(token, EDIT_END_POLLS)
    }

    /** Takes a Send from the photo grid without the banner as a new message of the user's, as [onSend] does. */
    fun onGridSend() {
        if (!bannerShown()) onSend()
    }

    /** Takes over the send of the waiting files, and returns false when it does so the send never reaches Discord. */
    fun passOn(request: CreateMessage): Boolean {
        val target = armed.get() ?: return true
        if (clock() - target.at > ARMED_FOR_MS) {
            disarm(target)
            return true
        }
        if (request.channelId != target.edit.channelId) return true
        val send = request.request
        val body = runCatching { JSONObject(send.payload.decodeToString()) }.getOrNull() ?: return true
        val uploads = body.optJSONArray("attachments")
        // Only a plain send of files belongs to the edit; a reply carries a message reference.
        if (uploads == null || uploads.length() == 0 || body.optString("content").isNotEmpty() ||
            body.has("message_reference")
        ) return true
        disarm(target)
        val (channelId, messageId) = target.edit

        // Discord serves the single-message route to bots only, so the message is read with `around`.
        Rest.get(ListMessages, channelId, query = mapOf("around" to messageId, "limit" to "1"))
            .thenCompose { read ->
                val message = read.body.first { it.id == messageId }
                if (message.attachments.size + uploads.length() > MAX_FILES) {
                    // The files go out as a new message, as they would without the patch.
                    Rest.send(CreateMessage, CreateMessage.Body(body), channelId)
                } else {
                    val attachments = JSONArray()
                    message.attachments.forEach { attachments.put(JSONObject().put("id", it.id)) }
                    for (i in 0 until uploads.length()) attachments.put(uploads.getJSONObject(i))
                    Rest.send(EditMessage, EditMessage.Body(JSONObject().put("attachments", attachments)), channelId, messageId)
                }
            }
            .whenComplete { sent, error ->
                if (error != null) {
                    send.respond(502, FAILED)
                } else {
                    // The send's nonce lets Discord swap its pending bubble for the edited or new message.
                    val message = sent.body.json
                    body.opt("nonce")?.let { message.put("nonce", it) }
                    send.respond(200, message.toString().toByteArray())
                }
            }
        return false
    }

    internal fun resetForTest() {
        editing = null
        armed.set(null)
        copyPressedAt = null
        copiedBanner = null
        bannerDueUntil = null
        clock = System::currentTimeMillis
        schedule = ::onTimer
    }

    private fun sendFilesOnceEditEnds(token: Armed, pollsLeft: Int) {
        schedule(EDIT_END_POLL_MS) {
            when {
                // A cancel, a new edit or another Save replaced this one.
                armed.get() !== token -> Unit
                bannerShown() -> if (pollsLeft > 0) sendFilesOnceEditEnds(token, pollsLeft - 1) else disarm(token)
                // A draft back in the box would go out with the files, so they wait for the user instead.
                !hasWaitingFiles() || Views.all(DRAFT).isNotEmpty() -> disarm(token)
                else -> Views.all(SEND).firstOrNull()?.let { Views.send(it, "press", WireValue.Record()) } ?: disarm(token)
            }
        }
    }

    private fun disarm(token: Armed) {
        armed.compareAndSet(token, null)
    }

    private fun onTimer(delayMs: Long, task: () -> Unit) {
        timer.schedule(task, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun bannerShown() = Views.all(BANNER_CANCEL).isNotEmpty()

    private fun hasWaitingFiles() = Views.all(WAITING_FILE).isNotEmpty()
}
