// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.GuestRuntime
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.MediaPicker
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.host.event.Picked
import app.reseam.discord.phoenix.host.event.Upload
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

private const val CODE_UNKNOWN_MESSAGE = 10008
private const val CODE_REQUEST_ENTITY_TOO_LARGE = 40005
private const val CODE_CANNOT_SEND_EMPTY_MESSAGE = 50006
private const val CODE_MISSING_PERMISSIONS = 50013

private const val DEFAULT_API_TIMEOUT_MS = 30_000L
private const val DEFAULT_UPLOAD_STALL_TIMEOUT_MS = 60_000L
private const val DEFAULT_PICKER_TIMEOUT_MS = 15 * 60_000L

private val API_BASE_URL = Regex(
    """^(https://(?:(?:canary|ptb|staging)\.)?discord(?:app)?\.com/api/v\d+)(?:/|$)""",
    RegexOption.IGNORE_CASE
)

private val ALLOWED_HEADERS = setOf(
    "authorization",
    "user-agent",
    "x-super-properties",
    "x-discord-locale",
    "x-discord-timezone",
    "accept-language"
)

internal enum class PickerKind(val wire: String) {
    MEDIA("media"),
    FILES("files")
}

internal data class PickedFile(
    val handle: String,
    val name: String,
    val mime: String,
    val size: Long
)

internal data class UploadSlot(
    val id: String,
    val uploadUrl: String,
    val uploadFilename: String
)

internal open class AttachmentException(message: String) : Exception(message)

/** A request that changes the message got no answer from Discord, so the change may still apply. */
internal class UnknownOutcomeException(message: String) : AttachmentException(message)

internal interface AttachmentBackend {
    fun pickFiles(kind: PickerKind, max: Int): CompletableFuture<List<PickedFile>>
    fun releaseHandles(handles: List<String>)
    fun getMessage(channelId: String, messageId: String): CompletableFuture<TrackedMessage>
    fun createUploadSlots(channelId: String, files: List<PickedFile>): CompletableFuture<List<UploadSlot>>
    fun uploadFile(
        slot: UploadSlot,
        file: PickedFile,
        onProgress: (Int) -> Unit,
        onCancelHandle: (() -> Unit) -> Unit
    ): CompletableFuture<Unit>

    fun patchMessageAttachments(channelId: String, messageId: String, attachments: JSONArray): CompletableFuture<TrackedMessage>
}

/**
 * Talks to Discord's native host modules ([MediaPicker], [Networking]) and REST API through Phoenix's bridge.
 */
internal object PhoenixAttachmentBackend : AttachmentBackend {
    private val installed = AtomicBoolean()
    private val progressListeners = ConcurrentHashMap<Int, (Long, Long) -> Unit>()
    private val timeoutExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "bliola-attachment-timer").apply { isDaemon = true }
    }

    @Volatile
    internal var apiTimeoutMs: Long = DEFAULT_API_TIMEOUT_MS

    @Volatile
    internal var uploadStallTimeoutMs: Long = DEFAULT_UPLOAD_STALL_TIMEOUT_MS

    @Volatile
    internal var pickerTimeoutMs: Long = DEFAULT_PICKER_TIMEOUT_MS

    @Volatile
    private var apiTemplate: Pair<String, List<Pair<String, String>>>? = null

    fun ensureInstalled() {
        if (!installed.compareAndSet(false, true)) return
        Phoenix.ungated {
            Host.on(Networking.Request) { request ->
                if (!Host.isOwn(request.id)) {
                    captureApiTemplate(request.url, request.headers)
                }
                true
            }
            Host.take(Upload) { upload ->
                val listener = progressListeners[upload.id] ?: return@take false
                listener(upload.sent, upload.total)
                true
            }
        }
    }

    internal fun captureApiTemplate(url: String, headers: List<Pair<String, String>>) {
        val base = API_BASE_URL.find(url)?.groupValues?.getOrNull(1) ?: return
        val hasAuth = headers.any { it.first.equals("authorization", ignoreCase = true) && it.second.isNotBlank() }
        if (!hasAuth) return
        val clean = headers.filter { it.first.lowercase(Locale.ROOT) in ALLOWED_HEADERS }
        apiTemplate = base to clean
    }

    internal fun resetForTest() {
        apiTemplate = null
        progressListeners.clear()
        apiTimeoutMs = DEFAULT_API_TIMEOUT_MS
        uploadStallTimeoutMs = DEFAULT_UPLOAD_STALL_TIMEOUT_MS
        pickerTimeoutMs = DEFAULT_PICKER_TIMEOUT_MS
    }

    override fun pickFiles(kind: PickerKind, max: Int): CompletableFuture<List<PickedFile>> {
        val future = CompletableFuture<List<PickedFile>>()
        val timeout = scheduleTimeout(future, pickerTimeoutMs, AttachmentException("Media picker timed out"))
        future.whenComplete { _, _ -> timeout.cancel(false) }

        Host.request(
            method = MediaPicker.Pick,
            answer = Picked,
            id = Picked::id,
            build = { id -> MediaPicker.Pick(id = id, kind = kind.wire, max = max) }
        ) { picked ->
            if (future.isDone) {
                releaseHandles(parsePickedFiles(picked).map { it.handle })
                return@request
            }
            try {
                when {
                    picked.denied == true -> future.completeExceptionally(
                        AttachmentException("Permission to access media was denied")
                    )
                    !picked.error.isNullOrBlank() -> future.completeExceptionally(
                        AttachmentException(picked.error!!)
                    )
                    else -> future.complete(parsePickedFiles(picked))
                }
            } catch (t: Throwable) {
                future.completeExceptionally(t)
            }
        }
        return future
    }

    override fun releaseHandles(handles: List<String>) {
        if (handles.isEmpty()) return
        Host.call(MediaPicker.Release, MediaPicker.Release(handles = handles))
    }

    override fun getMessage(channelId: String, messageId: String): CompletableFuture<TrackedMessage> =
        apiRequest("GET", "/channels/$channelId/messages/$messageId").thenApply { body ->
            val json = JSONObject(body)
            AttachmentTracker.recordMessageJson(json)
                ?: throw AttachmentException("Discord returned an unreadable message")
        }

    override fun createUploadSlots(channelId: String, files: List<PickedFile>): CompletableFuture<List<UploadSlot>> {
        val filesJson = JSONArray()
        files.forEachIndexed { index, file ->
            filesJson.put(
                JSONObject()
                    .put("id", index.toString())
                    .put("filename", file.name)
                    .put("file_size", file.size.coerceAtLeast(0L))
            )
        }
        val body = JSONObject().put("files", filesJson)
        return apiRequest(
            method = "POST",
            path = "/channels/$channelId/attachments",
            body = body,
            filenameHint = files.singleOrNull()?.name,
            forbiddenMessage = "You don't have permission to attach files here"
        ).thenApply { raw ->
            parseUploadSlots(raw, files.size)
        }
    }

    override fun uploadFile(
        slot: UploadSlot,
        file: PickedFile,
        onProgress: (Int) -> Unit,
        onCancelHandle: (() -> Unit) -> Unit
    ): CompletableFuture<Unit> {
        val future = CompletableFuture<Unit>()
        val mime = file.mime.ifBlank { "application/octet-stream" }
        val watchdog = AtomicReference<ScheduledFuture<*>?>(null)
        var requestId = -1

        fun resetWatchdog() {
            if (future.isDone) return
            val next = timeoutExecutor.schedule(
                {
                    if (!future.isDone) {
                        val id = requestId
                        if (id >= 0) {
                            progressListeners.remove(id)
                            runCatching { Host.call(Networking.Cancel, Networking.Cancel(id = id)) }
                        }
                        future.completeExceptionally(AttachmentException("Upload timed out"))
                    }
                },
                uploadStallTimeoutMs,
                TimeUnit.MILLISECONDS
            )
            watchdog.getAndSet(next)?.cancel(false)
            if (future.isDone) {
                watchdog.getAndSet(null)?.cancel(false)
            }
        }

        future.whenComplete { _, _ ->
            watchdog.getAndSet(null)?.cancel(false)
            if (requestId >= 0) progressListeners.remove(requestId)
        }

        Host.request(
            method = Networking.Upload,
            answer = Http,
            id = Http::id,
            build = { id ->
                requestId = id
                progressListeners[id] = { sent, total ->
                    resetWatchdog()
                    if (total > 0L) {
                        onProgress(((sent * 100L) / total).toInt().coerceIn(0, 100))
                    }
                }
                Networking.Upload(
                    id = id,
                    method = "PUT",
                    url = slot.uploadUrl,
                    headers = listOf("Content-Type" to mime),
                    file = file.handle,
                    contentType = mime
                )
            }
        ) { http ->
            progressListeners.remove(http.id)
            if (future.isDone) return@request
            when {
                http.error != null -> future.completeExceptionally(
                    AttachmentException("Upload failed (${http.error})")
                )
                http.status in 200..299 -> {
                    onProgress(100)
                    future.complete(Unit)
                }
                else -> future.completeExceptionally(
                    AttachmentException(
                        if (http.status == 413) "${file.name} is over your upload limit"
                        else "Upload failed (HTTP ${http.status})"
                    )
                )
            }
        }

        resetWatchdog()

        // Expose cancellation only after Host.request has enqueued the Upload frame so Cancel never races ahead of it.
        val cancelId = requestId
        onCancelHandle {
            if (cancelId >= 0) {
                progressListeners.remove(cancelId)
                runCatching { Host.call(Networking.Cancel, Networking.Cancel(id = cancelId)) }
            }
            future.completeExceptionally(CancellationException("Upload cancelled"))
        }

        return future
    }

    override fun patchMessageAttachments(
        channelId: String,
        messageId: String,
        attachments: JSONArray
    ): CompletableFuture<TrackedMessage> {
        val body = JSONObject().put("attachments", attachments)
        return apiRequest("PATCH", "/channels/$channelId/messages/$messageId", body, changesMessage = true).thenApply { raw ->
            // Once Discord replies 2xx, the edit is committed; never throw a parse error claiming "Message unchanged."
            runCatching {
                AttachmentTracker.recordMessageJson(JSONObject(raw))
            }.getOrNull() ?: TrackedMessage(id = messageId, channelId = channelId)
        }
    }

    private fun apiRequest(
        method: String,
        path: String,
        body: JSONObject? = null,
        filenameHint: String? = null,
        forbiddenMessage: String = "You can't edit this message anymore",
        changesMessage: Boolean = false
    ): CompletableFuture<String> {
        val future = CompletableFuture<String>()
        val template = apiTemplate
        if (template == null) {
            future.completeExceptionally(AttachmentException("Discord is not ready yet, try again"))
            return future
        }
        val (base, baseHeaders) = template
        val headers = if (body != null) baseHeaders + ("Content-Type" to "application/json") else baseHeaders
        val payload = body?.toString()?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
        fun noAnswer(message: String) =
            if (changesMessage) UnknownOutcomeException(message) else AttachmentException(message)
        val timeout = scheduleTimeout(future, apiTimeoutMs, noAnswer("Request timed out"))
        future.whenComplete { _, _ -> timeout.cancel(false) }

        Host.request(
            method = Networking.Request,
            answer = Http,
            id = Http::id,
            build = { id ->
                Networking.Request(
                    id = id,
                    method = method,
                    url = base + path,
                    headers = headers,
                    payload = payload
                )
            }
        ) { http ->
            if (future.isDone) return@request
            val text = http.payload.toString(StandardCharsets.UTF_8)
            when {
                http.error != null -> future.completeExceptionally(noAnswer("Request failed (${http.error})"))
                http.status in 200..299 -> future.complete(text)
                else -> future.completeExceptionally(mapDiscordError(http.status, text, filenameHint, forbiddenMessage))
            }
        }
        return future
    }

    private fun scheduleTimeout(
        future: CompletableFuture<*>,
        delayMs: Long,
        error: AttachmentException
    ): ScheduledFuture<*> = timeoutExecutor.schedule(
        { future.completeExceptionally(error) },
        delayMs,
        TimeUnit.MILLISECONDS
    )
}

internal fun parsePickedFiles(picked: Picked): List<PickedFile> {
    val array = picked.record.bridgeField("files") as? WireValue.Array ?: return emptyList()
    return array.items.mapNotNull { item ->
        val record = item as? WireValue.Record ?: return@mapNotNull null
        val handle = record.bridgeString("handle")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val name = record.bridgeString("uploadName")?.takeIf { it.isNotBlank() }
            ?: record.bridgeString("name")?.takeIf { it.isNotBlank() }
            ?: "attachment"
        val mime = record.bridgeString("mime")?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val size = record.bridgeLong("size") ?: 0L
        PickedFile(handle = handle, name = name, mime = mime, size = size)
    }
}

private fun WireValue.Record.bridgeField(name: String): WireValue? =
    GuestRuntime.bridgeId(name)?.let { fields[it] }

private fun WireValue.Record.bridgeString(name: String): String? =
    (bridgeField(name) as? WireValue.Bytes)?.text

private fun WireValue.Record.bridgeLong(name: String): Long? = when (val value = bridgeField(name)) {
    is WireValue.Integer -> value.value
    is WireValue.Float -> value.value.toLong()
    else -> null
}

internal fun parseUploadSlots(rawJson: String, expectedCount: Int): List<UploadSlot> {
    val trimmed = rawJson.trim()
    val array = if (trimmed.startsWith("[")) {
        JSONArray(trimmed)
    } else {
        JSONObject(trimmed).optJSONArray("attachments")
            ?: throw AttachmentException("Discord did not return upload URLs")
    }
    val slots = buildList(array.length()) {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val uploadUrl = item.optString("upload_url").takeIf { it.isNotEmpty() } ?: continue
            val uploadFilename = item.optString("upload_filename").takeIf { it.isNotEmpty() } ?: continue
            val id = item.opt("id")?.toString() ?: i.toString()
            add(UploadSlot(id = id, uploadUrl = uploadUrl, uploadFilename = uploadFilename))
        }
    }
    if (slots.size < expectedCount) {
        throw AttachmentException("Discord returned fewer upload slots than requested")
    }
    val byId = slots.associateBy { it.id }
    return (0 until expectedCount).map { index -> byId[index.toString()] ?: slots[index] }
}

internal fun mapDiscordError(
    status: Int,
    body: String,
    filenameHint: String? = null,
    forbiddenMessage: String = "You can't edit this message anymore"
): AttachmentException {
    val json = runCatching { JSONObject(body) }.getOrNull()
    val code = json?.takeIf { it.has("code") }?.optInt("code")
    val apiMessage = json?.optString("message")?.takeIf { it.isNotBlank() }
    val friendly = when {
        code == CODE_REQUEST_ENTITY_TOO_LARGE || status == 413 ->
            if (!filenameHint.isNullOrBlank()) "$filenameHint is over your upload limit"
            else "A file is over your upload limit"
        code == CODE_UNKNOWN_MESSAGE || status == 404 -> "Message was deleted"
        code == CODE_MISSING_PERMISSIONS || status == 403 -> forbiddenMessage
        code == CODE_CANNOT_SEND_EMPTY_MESSAGE -> "A message cannot be empty"
        status in 500..599 -> "Discord is having trouble, try again"
        apiMessage != null -> apiMessage
        else -> "Request failed (HTTP $status)"
    }
    return AttachmentException(friendly)
}
