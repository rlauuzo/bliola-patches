// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("ForwardWithoutSource")

package app.bliola.extension.discord.privacy

import android.util.Log
import app.bliola.extension.discord.chat.objects
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.discord.Attachment
import app.reseam.discord.phoenix.discord.AttachmentFlags
import app.reseam.discord.phoenix.discord.CloudAttachment
import app.reseam.discord.phoenix.discord.Message
import app.reseam.discord.phoenix.discord.MessageForwardOnly
import app.reseam.discord.phoenix.discord.MessageReference
import app.reseam.discord.phoenix.discord.MessageReferenceType
import app.reseam.discord.phoenix.discord.UploadAttachment
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.rest.CreateMessage
import app.reseam.discord.phoenix.rest.CreateMessageAttachments
import app.reseam.discord.phoenix.rest.ListMessages
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.rest.Route
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

private const val TIMEOUT_MS = 30_000

// phoenix-runtime 0.1.5 reads this route's answer as a list, but Discord sends the list inside an object.
private val CREATE_UPLOADS = Route(CreateMessageAttachments.method, CreateMessageAttachments.path, ::CreateMessageAttachments) { answer ->
    (answer as JSONObject).getJSONArray("attachments").objects().map(::CloudAttachment)
}

// A forward to several chats is one request each, which should not wait for each other's files.
private val workers = Executors.newCachedThreadPool { task -> Thread(task, "bliola-forward").apply { isDaemon = true } }

// The ids of the forwards being copied. Discord's host never got them, so a cancel of one is the patch's to follow. An
// id goes before its forward is answered, since Phoenix may use it again after that.
private val copying = ConcurrentHashMap.newKeySet<Int>()

private class Copy(val text: String, val files: List<Attachment>)

/**
 * Sends a forward as a new message with the same text and files. Discord's server takes no forward without its source
 * channel, so when the copy fails nothing is sent.
 */
fun forwardWithoutSource(switch: Switch) {
    // A copy goes on when the switch is turned off.
    Phoenix.ungated {
        Host.on(Networking.Cancel) { cancel ->
            copying.remove(cancel.id)
            true
        }
    }
    switch.gated {
        Rest.on(CreateMessage) { forward ->
            val source = forward.body.messageReference
            if (source?.type != MessageReferenceType.FORWARD) return@on true
            val request = forward.request
            copying.add(request.id)
            // Phoenix passes the forward on when this hook throws, so everything that can fail runs in the worker.
            workers.execute {
                try {
                    makeCopy(forward, source)
                    // Passed on under its own id, so Discord gets the server's answer. Rest would send it again after a
                    // 429, which in a channel with slowmode can be hours later.
                    if (copying.remove(request.id)) Host.call(Networking.Request, request)
                } catch (e: Exception) {
                    copying.remove(request.id)
                    Log.w("Bliola", "cannot forward a message without its source", e)
                    // Phoenix may send a request again after a server error.
                    forward.respond(400, JSONObject().put("message", "Could not copy the message to forward").put("code", 0))
                }
            }
            false
        }
    }
}

/** Makes the request of [forward] one that sends a copy of the [source] message. */
private fun makeCopy(forward: CreateMessage, source: MessageReference) {
    // Discord serves the single-message route to bots only, so the message is read with `around`.
    val read = Rest.get(ListMessages, source.channelId, query = mapOf("around" to source.messageId!!, "limit" to "1")).join()
    val copy = copyOf(read.body.first { it.id == source.messageId }, source.forwardOnly)
    check(copy.text.isNotBlank() || copy.files.isNotEmpty()) { "the message has no text or files" }

    val body = forward.body.json
    body.remove("message_reference")
    body.put("content", listOfNotNull(forward.body.content, copy.text).filter { it.isNotBlank() }.joinToString("\n"))
    body.put("attachments", JSONArray(upload(copy.files, forward.channelId)))
    // The copied text may mention people, who would be notified now that it is a message of its own.
    body.put("allowed_mentions", JSONObject().put("parse", JSONArray()))
    cleanSentLinks(body)
    forward.request.payload = body.toString().toByteArray()
}

private fun copyOf(message: Message, only: MessageForwardOnly?): Copy {
    // A message that is a forward itself has no text or files of its own.
    val original = message.messageSnapshots?.firstOrNull()?.let { Message(it.message.json) } ?: message
    if (only != null) return Copy("", original.attachments.filter { it.id in only.attachmentIds.orEmpty() })
    return Copy(original.content, original.attachments)
}

/** Uploads [files] to [channel] anew, as their links name the source channel, and returns them as a message lists them. */
private fun upload(files: List<Attachment>, channel: String): List<JSONObject> {
    if (files.isEmpty()) return emptyList()
    val uploads = files.mapIndexed { index, file ->
        UploadAttachment().apply {
            id = index.toString()
            filename = nameOf(file)
            fileSize = file.size
        }
    }
    val targets = Rest.send(CREATE_UPLOADS, CreateMessageAttachments.Body().also { it.files = uploads.toMutableList() }, channel).join().body
    return files.zip(uploads) { file, upload ->
        val target = targets.first { it.id == upload.id }
        copyFile(file.url, target.uploadUrl, file.size)
        JSONObject().put("id", upload.id).put("filename", upload.filename).put("uploaded_filename", target.uploadFilename)
            .putOpt("description", file.description)
    }
}

private fun nameOf(file: Attachment): String {
    val name = sentFileName(file.filename)
    val spoiler = file.isSpoiler == true || file.flags?.contains(AttachmentFlags.IS_SPOILER) == true
    return if (spoiler) SPOILER + name.removePrefix(SPOILER) else name
}

private fun copyFile(from: String, to: String, size: Long) = connect(from) { download ->
    download.checkStatus()
    connect(to) { upload ->
        upload.requestMethod = "PUT"
        upload.doOutput = true
        // A video may be too large to hold in memory.
        upload.setFixedLengthStreamingMode(size)
        // Google's storage fails when this names a type, and Java fills in a form's when it is not set.
        upload.setRequestProperty("Content-Type", "")
        upload.outputStream.use { download.inputStream.copyTo(it) }
        upload.checkStatus()
    }
}

private fun connect(url: String, use: (HttpURLConnection) -> Unit) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        // Android's own User-Agent names the phone's model.
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        use(connection)
    } finally {
        connection.disconnect()
    }
}

private fun HttpURLConnection.checkStatus() = check(responseCode in 200..299) { "$requestMethod of a file: HTTP $responseCode" }
