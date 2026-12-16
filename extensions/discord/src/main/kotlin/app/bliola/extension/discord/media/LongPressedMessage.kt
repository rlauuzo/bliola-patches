// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.rest.CreateMessage
import app.reseam.discord.phoenix.rest.EditMessage
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.field
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

private const val MESSAGE_ROW = "message-row"
private const val MAX_INDEXED_ATTACHMENTS = 2_000

private val ATTACHMENT_LINK = Regex("""/attachments/\d+/(\d+)/""")
private val ATTACHMENT_VIEW_ID = Regex("""^att-(\d+)-\d+(?:-.*)?$""")

// Discord names the parts of a message row `message.<part>:<messageId>`, such as avatar, author, timestamp and content.
private val MESSAGE_PART_ID = Regex("""^message\.([a-z]+):(\d+)$""")

private val MESSAGE_PART = view { accessibilityIdStartingWith("message.") }
private val ATTACHMENT_VIEW = view { accessibilityIdStartingWith("att-") }
private val ATTACHMENT_IMAGE = view { has(::isAttachmentImage, true) }
private val PICKED_IMAGE = view { has(::isPicked, true) }
private val STAGED_PICK = view {
    within(MESSAGE_BOX)
    has(::isPicked, true)
}

// While the photo grid is open, Discord draws the message box's Send button as this view instead of SEND.
private val GRID_SEND = view { accessibilityId("mk-send-fab") }

// A picked file that went out in two messages names neither.
private const val AMBIGUOUS = ""

private fun isPicked(view: View) = view.uri?.startsWith("picked://") == true

private fun isAttachmentImage(view: View) = view.uri?.let(ATTACHMENT_LINK::containsMatchIn) == true

private fun attachmentViewMessage(view: View) = ATTACHMENT_VIEW_ID.matchEntire(view.accessibilityId.orEmpty())?.groupValues?.get(1)

/** Remembers which message the user long-pressed last, so a feature can tell which message an action sheet is for. */
internal object LongPressedMessage {
    private val installed = AtomicBoolean()

    // A row that shows only a file names its message nowhere but in the file's link.
    private val messageByAttachment = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) =
            size > MAX_INDEXED_ATTACHMENTS
    }

    private val attachmentCounts = object : LinkedHashMap<String, Int>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>) = size > MAX_INDEXED_ATTACHMENTS
    }

    @Volatile
    private var last: String? = null

    // A file sent in this session shows as its picked copy, with no link, until Discord reloads the message.
    private val messageByPick = HashMap<String, String>()
    private val picksByNonce = ConcurrentHashMap<String, List<String>>()

    @Volatile
    private var picksAtSend: List<String> = emptyList()

    /** The id of the message long-pressed last, or null when the last long-press hit no message. */
    fun id(): String? = last

    /** How many files [messageId] has, or null when Discord has not loaded it. */
    fun attachmentCount(messageId: String): Int? = synchronized(messageByAttachment) { attachmentCounts[messageId] }

    fun ensureInstalled() {
        if (!installed.compareAndSet(false, true)) return
        Phoenix.ungated {
            // Covers created and updated messages and every loaded page of history, but not the user's own sends.
            Messages.edit { message -> record(message.json) }
            Rest.onResponse(EditMessage) { response -> record(response.body.json) }
            Rest.onResponse(CreateMessage) { response -> recordSent(response.body.json) }
            for (send in listOf(SEND, GRID_SEND)) {
                Views.on(send, "press") { _, _ ->
                    picksAtSend = Views.all(STAGED_PICK).mapNotNull { it.uri }
                    true
                }
            }
            Rest.on(CreateMessage) { request ->
                val picks = picksAtSend
                // Reading `request.body` would make Discord re-serialize every send, so the payload is read here.
                val body = if (picks.isEmpty()) null else runCatching { JSONObject(request.request.payload.decodeToString()) }.getOrNull()
                val nonce = body?.opt("nonce")?.toString()
                // A sticker or GIF carries no attachments, so the staged files wait for their own send.
                if (nonce != null && (body.optJSONArray("attachments")?.length() ?: 0) > 0) {
                    picksByNonce[nonce] = picks
                    picksAtSend = emptyList()
                }
                true
            }
            Views.on(view { on("rowLongPress") }, "rowLongPress") { list, value ->
                val index = (value.field("index") as? WireValue.Integer)?.value?.toInt()
                remember(index?.let { list.row(it) }?.let(::ofRow))
                true
            }
            Views.on(view { on("longPress") }, "longPress") { pressed, _ ->
                remember(ofPress(pressed))
                true
            }
        }
    }

    internal fun record(json: JSONObject) {
        val id = json.optString("id").takeIf { it.isNotEmpty() } ?: return
        val attachments = json.optJSONArray("attachments") ?: return
        synchronized(messageByAttachment) {
            attachmentCounts[id] = attachments.length()
            for (i in 0 until attachments.length()) {
                val attachmentId = attachments.optJSONObject(i)?.optString("id").orEmpty()
                if (attachmentId.isNotEmpty()) messageByAttachment[attachmentId] = id
            }
        }
    }

    /** Records a message Discord sent for the user, and maps the picked files it went out with to it. */
    internal fun recordSent(json: JSONObject) {
        record(json)
        val id = json.optString("id").takeIf { it.isNotEmpty() } ?: return
        val nonce = json.opt("nonce")?.toString() ?: return
        val picks = picksByNonce.remove(nonce) ?: return
        synchronized(messageByPick) {
            picks.forEach { pick -> messageByPick[pick] = messageByPick[pick]?.takeIf { it != id }?.let { AMBIGUOUS } ?: id }
        }
    }

    // A long-press that names no message clears the last one, so an old message never reaches a later edit.
    internal fun remember(messageId: String?) {
        last = messageId
    }

    internal fun resetForTest() {
        synchronized(messageByAttachment) {
            messageByAttachment.clear()
            attachmentCounts.clear()
        }
        synchronized(messageByPick) { messageByPick.clear() }
        picksByNonce.clear()
        picksAtSend = emptyList()
        last = null
    }

    internal fun ofRow(row: View): String? =
        partMessage(row) ?: row.findAll(ATTACHMENT_VIEW).firstNotNullOfOrNull(::attachmentViewMessage) ?: linkedMessage(row)
            ?: pickedMessage(row)

    internal fun ofPress(pressed: View): String? {
        if (pressed.accessibilityId == MESSAGE_ROW) return ofRow(pressed)
        val row = pressed.ancestors.firstOrNull { it.accessibilityId == MESSAGE_ROW }
        // `find` searches only below a view, so the pressed view and the tiles around it are checked directly.
        val tile = (sequenceOf(pressed) + pressed.ancestors.takeWhile { it !== row })
            .firstNotNullOfOrNull(::attachmentViewMessage)
            ?: pressed.findAll(ATTACHMENT_VIEW).firstNotNullOfOrNull(::attachmentViewMessage)
        // A row header names its own message, so it wins over a link that a reply preview may hold.
        return tile ?: row?.let(::partMessage) ?: linkedMessage(pressed) ?: pickedMessage(pressed) ?: row?.let(::ofRow)
    }

    // The timestamp only shows in the row's own header, so it names the row's message even above a reply preview.
    private fun partMessage(root: View): String? {
        val parts = root.findAll(MESSAGE_PART).mapNotNull { MESSAGE_PART_ID.matchEntire(it.accessibilityId.orEmpty()) }
        val chosen = parts.firstOrNull { it.groupValues[1] == "timestamp" } ?: parts.firstOrNull()
        return chosen?.groupValues?.get(2)
    }

    // Any one file that names the message is enough, so every image in the row is tried.
    private fun pickedMessage(root: View): String? {
        val picks = (listOf(root).filter(::isPicked) + root.findAll(PICKED_IMAGE)).mapNotNull { it.uri }
        return synchronized(messageByPick) { picks.firstNotNullOfOrNull { pick -> messageByPick[pick]?.takeIf { it != AMBIGUOUS } } }
    }

    private fun linkedMessage(root: View): String? {
        val images = listOf(root).filter(::isAttachmentImage) + root.findAll(ATTACHMENT_IMAGE)
        val attachmentIds = images.mapNotNull { ATTACHMENT_LINK.find(it.uri.orEmpty())?.groupValues?.get(1) }
        return synchronized(messageByAttachment) { attachmentIds.firstNotNullOfOrNull { messageByAttachment[it] } }
    }
}
