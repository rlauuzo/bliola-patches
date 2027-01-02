// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("FileNames")

package app.bliola.extension.discord.privacy

import app.bliola.extension.discord.chat.objects
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.rest.CreateMessageAttachments
import app.reseam.discord.phoenix.rest.Rest
import org.json.JSONObject

/** Discord hides a file behind a spoiler when its name starts with this. */
internal const val SPOILER = "SPOILER_"

private const val NAME_LENGTH = 8
private val NAME_CHARACTERS = ('a'..'z') + ('0'..'9')
private val EXTENSION = Regex("(?:\\.tar)?\\.([a-z0-9]+)$", RegexOption.IGNORE_CASE)

// The end of any other name may say something, as in "John.Smith" or "2026.12.27".
private val FILE_TYPES = listOf(
    "jpg jpeg jfif png apng gif webp avif heic heif bmp tif tiff svg ico psd",
    "mp4 m4v mov webm mkv avi 3gp mpg mpeg mp3 m4a aac ogg oga opus flac wav mid midi",
    "pdf doc docx xls xlsx ppt pptx odt ods odp rtf epub csv txt md log srt ics vcf ttf otf woff woff2",
    "zip rar 7z tar gz tgz bz2 xz zst apk apks apkm xapk exe msi dmg iso jar",
    "json xml yml yaml toml ini cfg conf html css js jsx ts tsx py java kt kts c cc cpp h hpp cs go rs rb php swift lua sh",
    "bat ps1 sql gradle diff patch"
).flatMap { it.split(' ') }.toSet()

@Volatile
private var anonymous: Switch? = null

fun anonymousFileNames(switch: Switch) {
    anonymous = switch
    switch.gated {
        Rest.edit(CreateMessageAttachments) { upload -> upload.body.files.forEach { it.filename = randomName(it.filename) } }
        // What sends an uploaded file names it again: a message, an edit, a scheduled message, a forum post or a command.
        Host.edit(Networking.Request) { request ->
            // The upload itself goes to another host, and may be a JSON file.
            if ("/api/" !in request.url) return@edit
            val text = request.payload.decodeToString()
            if (!text.startsWith("{") || "\"uploaded_filename\"" !in text) return@edit
            val body = JSONObject(text)
            listOfNotNull(body, body.optJSONObject("message"), body.optJSONObject("data"))
                .flatMap { it.optJSONArray("attachments").objects() }
                .forEach(::hideFileName)
            request.payload = body.toString().toByteArray()
        }
    }
}

/**
 * Gives [attachment] a random name while Anonymous file names is on. Requests a feature sends itself skip the hooks
 * above, so it passes their files here.
 */
internal fun hideFileName(attachment: JSONObject) {
    // A file already on the message has no upload. A voice message has a waveform, and Discord names it the same for everyone.
    if (!attachment.has("uploaded_filename") || attachment.has("waveform")) return
    (attachment.opt("filename") as? String)?.let { attachment.put("filename", sentFileName(it)) }
}

internal fun sentFileName(name: String): String = if (anonymous?.enabled == true) randomName(name) else name

/** A random name that keeps what Discord and other apps read from [name]: its spoiler mark and a common extension. */
internal fun randomName(name: String): String {
    val spoiler = if (name.startsWith(SPOILER)) SPOILER else ""
    val random = List(NAME_LENGTH) { NAME_CHARACTERS.random() }.joinToString("")
    val extension = EXTENSION.find(name)?.takeIf { it.groupValues[1].lowercase() in FILE_TYPES }
    return spoiler + random + extension?.value.orEmpty()
}
