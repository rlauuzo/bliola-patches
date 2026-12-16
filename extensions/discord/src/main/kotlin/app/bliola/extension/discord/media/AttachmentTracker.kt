// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.MessageDelete
import app.reseam.discord.phoenix.gateway.MessageUpdate
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.rest.CreateMessage
import app.reseam.discord.phoenix.rest.EditMessage
import app.reseam.discord.phoenix.rest.GetCurrentUser
import app.reseam.discord.phoenix.rest.GetMessage
import app.reseam.discord.phoenix.rest.ListMessages
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.field
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_ATTACHMENTS = 10

private const val MAX_CACHED_MESSAGES = 500
private const val PLAIN_MESSAGE = 0
private const val REPLY_MESSAGE = 19
private const val ATTACHMENT_FLAG_IS_THUMBNAIL = 1 shl 1
private const val SAME_GESTURE_WINDOW_NANOS = 500_000_000L

private val ATTACHMENT_URL = Regex("""/attachments/(\d+)/(\d+)/""")
private val ATTACHMENT_VIEW_ID = Regex("""^att-(\d+)-(\d+)(?:-.*)?$""")
private const val MESSAGE_CONTENT_PREFIX = "message.content:"
private val CHANNEL_MESSAGES_URL = Regex("""/channels/(\d+)/messages(?:/|\?|$)""")
private val MEDIA_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif",
    "mp4", "mov", "webm", "mkv", "m4v", "3gp"
)

internal data class TrackedAttachment(
    val id: String,
    val filename: String,
    val contentType: String? = null,
    val isThumbnail: Boolean = false
) {
    /** Whether this attachment is an image or video suited for Android's Photo Picker. */
    val isMedia: Boolean
        get() {
            val mime = contentType?.lowercase(Locale.ROOT)
            if (mime != null) return mime.startsWith("image/") || mime.startsWith("video/")
            val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return ext in MEDIA_EXTENSIONS
        }
}

internal data class TrackedMessage(
    val id: String,
    val channelId: String,
    val authorId: String? = null,
    val type: Int? = null,
    val hasSnapshots: Boolean = false,
    val content: String? = null,
    val attachments: List<TrackedAttachment>? = null,
    val editedTimestamp: String? = null
) {
    val attachmentCount: Int
        get() = attachments?.size ?: 0

    /** Whether Discord's API permits editing attachments on this message. */
    fun canEditAttachments(currentUserId: String?): Boolean {
        if (hasSnapshots) return false
        if (type != null && type != PLAIN_MESSAGE && type != REPLY_MESSAGE) return false
        if (currentUserId != null && authorId != null && authorId != currentUserId) return false
        return true
    }

    /** Whether removing [attachmentId] would leave the message completely empty. */
    fun wouldBeEmptyWithout(attachmentId: String): Boolean {
        val current = attachments ?: return false
        val remainingVisible = current.count { !it.isThumbnail && it.id != attachmentId }
        return remainingVisible == 0 && content.isNullOrEmpty()
    }
}

/** Raw target captured at the moment a user long-presses a message row or an attachment view. */
internal data class LongPressTarget(
    val channelId: String? = null,
    val messageId: String? = null,
    val attachmentId: String? = null,
    val capturedAtNanos: Long = 0L
)

/** Fully resolved target with concrete [channelId] and [messageId]. */
internal data class ResolvedTarget(
    val channelId: String,
    val messageId: String,
    val attachmentId: String? = null,
    val message: TrackedMessage? = null
)

/**
 * Tracks the signed-in user, recently observed messages, and the most recent message/attachment long-press
 * so action-sheet buttons know which message and attachment to operate on.
 */
internal object AttachmentTracker {
    private val installed = AtomicBoolean()
    private val lock = Any()
    private val byMessageId = object : LinkedHashMap<String, TrackedMessage>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackedMessage>): Boolean {
            if (size <= MAX_CACHED_MESSAGES) return false
            eldest.value.attachments?.forEach { byAttachmentId.remove(it.id, eldest.key) }
            return true
        }
    }
    private val byAttachmentId = HashMap<String, String>()

    internal var clockNanos: () -> Long = System::nanoTime

    @Volatile
    var currentUserId: String? = null
        private set

    @Volatile
    var activeChannelId: String? = null
        private set

    @Volatile
    var lastTarget: LongPressTarget? = null
        private set

    fun ensureInstalled() {
        if (!installed.compareAndSet(false, true)) return
        Phoenix.ungated {
            Gateway.on(Ready) { ready ->
                val userId = ready.json.optJSONObject("user")?.optString("id")?.takeIf { it.isNotEmpty() }
                if (userId != null) {
                    if (currentUserId != null && currentUserId != userId) {
                        clearMessages()
                    }
                    currentUserId = userId
                }
                true
            }
            Rest.onResponse(GetCurrentUser) { response ->
                val userId = response.body.json.optString("id").takeIf { it.isNotEmpty() }
                if (userId != null) currentUserId = userId
            }
            Messages.edit { message ->
                recordMessageJson(message.json)
            }
            Gateway.on(MessageUpdate) { update ->
                recordMessageJson(update.json)
                true
            }
            Gateway.on(MessageDelete) { deleted ->
                evictMessage(deleted.id)
                true
            }
            Rest.onResponse(GetMessage) { recordMessageJson(it.body.json) }
            Rest.onResponse(EditMessage) { recordMessageJson(it.body.json) }
            Rest.onResponse(CreateMessage) { recordMessageJson(it.body.json) }
            Rest.on(ListMessages) { request ->
                activeChannelId = request.channelId
                true
            }
            Host.on(Networking.Request) { request ->
                if (!Host.isOwn(request.id)) {
                    CHANNEL_MESSAGES_URL.find(request.url)?.groupValues?.getOrNull(1)?.let { channelId ->
                        activeChannelId = channelId
                    }
                }
                true
            }

            // Capture message row long-presses on chat lists.
            Views.on(view { on("rowLongPress") }, "rowLongPress") { list, value ->
                val index = (value.field("index") as? WireValue.Integer)?.value?.toInt()
                val row = index?.let { list.row(it) }
                recordTarget(row?.let(::extractFromMessageRow), preserveSameMessageAttachment = true)
                true
            }

            // Capture direct long-presses on attachment tiles (or message subviews).
            Views.on(view { on("longPress") }, "longPress") { pressed, _ ->
                recordTarget(extractFromLongPressedView(pressed), preserveSameMessageAttachment = true)
                true
            }
        }
    }

    internal fun recordMessageJson(json: JSONObject): TrackedMessage? {
        val id = json.optString("id").takeIf { it.isNotEmpty() } ?: return null
        val channelId = json.optString("channel_id").takeIf { it.isNotEmpty() }
        synchronized(lock) {
            val previous = byMessageId[id]
            val resolvedChannel = channelId ?: previous?.channelId ?: return null
            val authorId = if (json.has("author") && !json.isNull("author")) {
                json.optJSONObject("author")?.optString("id")?.takeIf { it.isNotEmpty() }
            } else {
                previous?.authorId
            }
            val type = if (json.has("type") && !json.isNull("type")) {
                json.optInt("type")
            } else {
                previous?.type
            }
            val hasSnapshots = if (json.has("message_snapshots")) {
                (json.optJSONArray("message_snapshots")?.length() ?: 0) > 0
            } else {
                previous?.hasSnapshots ?: false
            }
            val content = if (json.has("content") && !json.isNull("content")) {
                json.optString("content")
            } else {
                previous?.content
            }
            val attachments = if (json.has("attachments") && !json.isNull("attachments")) {
                parseAttachments(json.optJSONArray("attachments"))
            } else {
                previous?.attachments
            }
            val editedTimestamp = if (json.has("edited_timestamp") && !json.isNull("edited_timestamp")) {
                json.optString("edited_timestamp").takeIf { it.isNotEmpty() }
            } else {
                previous?.editedTimestamp
            }

            previous?.attachments?.forEach { byAttachmentId.remove(it.id, id) }
            val updated = TrackedMessage(
                id = id,
                channelId = resolvedChannel,
                authorId = authorId,
                type = type,
                hasSnapshots = hasSnapshots,
                content = content,
                attachments = attachments,
                editedTimestamp = editedTimestamp
            )
            byMessageId[id] = updated
            attachments?.forEach { byAttachmentId[it.id] = id }
            return updated
        }
    }

    internal fun message(messageId: String): TrackedMessage? = synchronized(lock) { byMessageId[messageId] }

    internal fun messageForAttachment(attachmentId: String): TrackedMessage? = synchronized(lock) {
        val messageId = byAttachmentId[attachmentId] ?: return null
        byMessageId[messageId]
    }

    internal fun resolve(target: LongPressTarget? = lastTarget): ResolvedTarget? {
        if (target == null) return null
        val cachedByMsg = target.messageId?.let(::message)
        val cachedByAtt = target.attachmentId?.let(::messageForAttachment)
        val cached = cachedByMsg ?: cachedByAtt
        val messageId = target.messageId ?: cached?.id ?: return null
        // Prefer the authoritative cached message's channel over URL-scraped channel IDs.
        val channelId = cached?.channelId ?: target.channelId ?: activeChannelId ?: return null
        return ResolvedTarget(
            channelId = channelId,
            messageId = messageId,
            attachmentId = target.attachmentId,
            message = cached
        )
    }

    internal fun extractFromMessageRow(row: View): LongPressTarget? {
        var messageId: String? = null
        var channelId: String? = null
        var fallbackAttachmentId: String? = null

        fun walk(node: View, insideOwnAttachment: Boolean) {
            val id = node.accessibilityId
            var inAttachment = insideOwnAttachment
            if (id != null) {
                if (messageId == null && id.startsWith(MESSAGE_CONTENT_PREFIX)) {
                    id.substring(MESSAGE_CONTENT_PREFIX.length).takeIf { it.isNotEmpty() }?.let { messageId = it }
                } else {
                    ATTACHMENT_VIEW_ID.matchEntire(id)?.let { match ->
                        if (messageId == null) messageId = match.groupValues[1]
                        if (match.groupValues[1] == messageId) inAttachment = true
                    }
                }
            }
            // Only extract CDN URLs from this message's own `att-<messageId>-…` subtree so
            // reply preview thumbnails or embedded links from other channels are ignored.
            if (inAttachment && (channelId == null || fallbackAttachmentId == null)) {
                node.uri?.let { ATTACHMENT_URL.find(it) }?.let { match ->
                    if (channelId == null) channelId = match.groupValues[1]
                    if (fallbackAttachmentId == null) fallbackAttachmentId = match.groupValues[2]
                }
            }
            node.children.forEach { walk(it, inAttachment) }
        }

        walk(row, insideOwnAttachment = false)
        if (messageId == null && fallbackAttachmentId != null) {
            messageId = messageForAttachment(fallbackAttachmentId)?.id
        }
        if (messageId == null) return null
        return LongPressTarget(channelId = channelId, messageId = messageId)
    }

    internal fun extractFromLongPressedView(pressed: View): LongPressTarget? {
        if (pressed.accessibilityId == "message-row") {
            return extractFromMessageRow(pressed)
        }

        var channelId: String? = null
        var messageId: String? = null
        var attachmentId: String? = null
        var insideAttachmentFromAncestor = false
        var messageRow: View? = null

        // 1. Inspect ancestors up to the enclosing message-row to see if the pressed view sits inside an attachment tile.
        for (ancestor in pressed.ancestors) {
            val a11y = ancestor.accessibilityId
            if (a11y != null) {
                ATTACHMENT_VIEW_ID.matchEntire(a11y)?.let { match ->
                    insideAttachmentFromAncestor = true
                    if (messageId == null) messageId = match.groupValues[1]
                    extractSnowflake(match.groupValues[2])?.let { if (attachmentId == null) attachmentId = it }
                }
                if (a11y == "message-row") {
                    messageRow = ancestor
                    break
                }
            }
        }

        // 2. Inspect the pressed view and its own subtree (exact tile in a multi-attachment mosaic).
        fun walk(node: View, insideAttachment: Boolean) {
            val a11y = node.accessibilityId
            var inAtt = insideAttachment
            if (a11y != null) {
                ATTACHMENT_VIEW_ID.matchEntire(a11y)?.let { match ->
                    inAtt = true
                    if (messageId == null) messageId = match.groupValues[1]
                    extractSnowflake(match.groupValues[2])?.let { if (attachmentId == null) attachmentId = it }
                }
                if (messageId == null && a11y.startsWith(MESSAGE_CONTENT_PREFIX)) {
                    a11y.substring(MESSAGE_CONTENT_PREFIX.length).takeIf { it.isNotEmpty() }?.let { messageId = it }
                }
            }
            // Read CDN URLs only inside an attachment subtree (or on standalone media views outside a message row).
            val allowUrl = inAtt || (messageRow == null && node.uri != null)
            if (allowUrl && (channelId == null || attachmentId == null)) {
                node.uri?.let { ATTACHMENT_URL.find(it) }?.let { match ->
                    if (channelId == null) channelId = match.groupValues[1]
                    if (attachmentId == null) attachmentId = match.groupValues[2]
                }
            }
            node.children.forEach { walk(it, inAtt) }
        }

        walk(pressed, insideAttachment = insideAttachmentFromAncestor)

        // 3. Ignore long-presses that aren't inside a message row and didn't hit an attachment.
        if (messageRow == null && attachmentId == null && messageId == null) return null

        // 4. Fill in messageId (and channelId fallback) from the enclosing message-row if still unknown.
        if (messageId == null && messageRow != null) {
            val rowTarget = extractFromMessageRow(messageRow)
            if (rowTarget != null) {
                messageId = rowTarget.messageId
                if (channelId == null) channelId = rowTarget.channelId
            }
        }
        if (messageId == null && attachmentId != null) {
            val cached = messageForAttachment(attachmentId)
            if (cached != null) {
                messageId = cached.id
                if (channelId == null) channelId = cached.channelId
            }
        }
        if (messageId == null && attachmentId == null) return null

        return LongPressTarget(
            channelId = channelId,
            messageId = messageId,
            attachmentId = attachmentId
        )
    }

    private fun recordTarget(extracted: LongPressTarget?, preserveSameMessageAttachment: Boolean) {
        synchronized(lock) {
            if (extracted == null) {
                lastTarget = null
                return
            }
            val now = clockNanos()
            val stamped = extracted.copy(capturedAtNanos = now)
            val previous = lastTarget
            if (preserveSameMessageAttachment &&
                stamped.attachmentId == null &&
                previous != null &&
                previous.attachmentId != null &&
                previous.messageId != null &&
                previous.messageId == stamped.messageId &&
                (now - previous.capturedAtNanos) in 0L..SAME_GESTURE_WINDOW_NANOS
            ) {
                lastTarget = previous.copy(
                    channelId = previous.channelId ?: stamped.channelId
                )
            } else {
                lastTarget = stamped
            }
        }
    }

    internal fun setTargetForTest(target: LongPressTarget?) {
        lastTarget = target?.copy(capturedAtNanos = clockNanos())
    }

    internal fun setCurrentUserForTest(userId: String?) {
        currentUserId = userId
    }

    internal fun resetForTest() {
        clearMessages()
        clockNanos = System::nanoTime
        currentUserId = null
        activeChannelId = null
        lastTarget = null
    }

    private fun clearMessages() = synchronized(lock) {
        byMessageId.clear()
        byAttachmentId.clear()
    }

    private fun evictMessage(id: String) = synchronized(lock) {
        byMessageId.remove(id)?.attachments?.forEach { byAttachmentId.remove(it.id, id) }
    }

    private fun extractSnowflake(raw: String): String? =
        raw.takeIf { it.length >= 15 }

    private fun parseAttachments(array: JSONArray?): List<TrackedAttachment> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id").takeIf { it.isNotEmpty() } ?: continue
                val filename = item.optString("filename", "")
                val contentType = item.optString("content_type").takeIf { it.isNotBlank() }
                val flags = item.optInt("flags", 0)
                add(
                    TrackedAttachment(
                        id = id,
                        filename = filename,
                        contentType = contentType,
                        isThumbnail = (flags and ATTACHMENT_FLAG_IS_THUMBNAIL) != 0
                    )
                )
            }
        }
    }
}
