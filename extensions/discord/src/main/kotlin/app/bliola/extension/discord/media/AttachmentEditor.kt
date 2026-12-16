// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

/** Progress and outcome feedback for attachment operations. */
internal interface AttachmentFeedback {
    fun onUploadStart(title: String, onCancel: () -> Unit): UploadHandle
    fun onSuccess(message: String)
    fun onError(message: String)

    interface UploadHandle {
        fun update(title: String, percent: Int, cancellable: Boolean = true)
        fun dismiss()
    }
}

/**
 * Coordinates picking, uploading, patching, and deleting attachments on sent messages.
 *
 * Edits on the same message are serialized so concurrent operations never clobber one another;
 * edits on different messages run independently.
 */
internal class AttachmentEditor(
    private val backend: AttachmentBackend,
    private val currentUserId: () -> String?,
    private val feedback: AttachmentFeedback
) {
    private val queues = ConcurrentHashMap<String, CompletableFuture<Unit>>()

    /** Picks up to the remaining attachment slots and appends them to the message. */
    fun addAttachments(
        channelId: String,
        messageId: String,
        knownAttachmentCount: Int = 0,
        kind: PickerKind = PickerKind.MEDIA
    ): CompletableFuture<Unit> {
        val remaining = MAX_ATTACHMENTS - knownAttachmentCount
        if (remaining <= 0) {
            feedback.onError("A message holds at most $MAX_ATTACHMENTS attachments")
            return CompletableFuture.completedFuture(Unit)
        }
        return backend.pickFiles(kind, remaining).handle { picked, error ->
            if (error != null) {
                reportError(error, changed = false)
                CompletableFuture.completedFuture(Unit)
            } else if (picked.isNullOrEmpty()) {
                CompletableFuture.completedFuture(Unit)
            } else {
                enqueue(channelId, messageId) {
                    runAdd(channelId, messageId, picked)
                }
            }
        }.thenCompose { it }
    }

    /** Picks a single replacement file and swaps it into [replacedAttachmentId]'s position. */
    fun replaceAttachment(
        channelId: String,
        messageId: String,
        replacedAttachmentId: String,
        kind: PickerKind = PickerKind.MEDIA
    ): CompletableFuture<Unit> {
        return backend.pickFiles(kind, 1).handle { picked, error ->
            if (error != null) {
                reportError(error, changed = false)
                CompletableFuture.completedFuture(Unit)
            } else if (picked.isNullOrEmpty()) {
                CompletableFuture.completedFuture(Unit)
            } else {
                val file = picked.first()
                val extraHandles = picked.drop(1).map { it.handle }
                if (extraHandles.isNotEmpty()) backend.releaseHandles(extraHandles)
                enqueue(channelId, messageId) {
                    runReplace(channelId, messageId, replacedAttachmentId, file)
                }
            }
        }.thenCompose { it }
    }

    /**
     * Removes [removedAttachmentId]. If removing it leaves a message with no text and no visible
     * attachments, deletes the whole message instead (Discord rejects an empty PATCH with 50006).
     */
    fun removeAttachment(
        channelId: String,
        messageId: String,
        removedAttachmentId: String
    ): CompletableFuture<Unit> = enqueue(channelId, messageId) {
        runRemove(channelId, messageId, removedAttachmentId)
    }

    private fun runAdd(
        channelId: String,
        messageId: String,
        files: List<PickedFile>
    ): CompletableFuture<Unit> {
        val handles = files.map { it.handle }
        val cancelGate = AtomicBoolean(true)
        val cancelled = AtomicBoolean()
        val cancelCurrent = AtomicReference<(() -> Unit)?>(null)
        val abortFuture = CompletableFuture<Unit>()
        val firstLabel = uploadLabel(files.first().name, 1, files.size)
        val progress = feedback.onUploadStart(firstLabel) {
            if (cancelGate.compareAndSet(true, false)) {
                cancelled.set(true)
                cancelCurrent.get()?.invoke()
                abortFuture.completeExceptionally(CancellationException("Upload cancelled"))
            }
        }
        val pipeline = backend.getMessage(channelId, messageId)
            .thenCompose { initial ->
                checkNotCancelled(cancelled)
                requireEditable(initial)
                if (initial.attachmentCount + files.size > MAX_ATTACHMENTS) {
                    throw AttachmentException("A message holds at most $MAX_ATTACHMENTS attachments")
                }
                backend.createUploadSlots(channelId, files)
            }
            .thenCompose { slots ->
                checkNotCancelled(cancelled)
                uploadSequentially(files, slots, cancelled, cancelCurrent, progress).thenApply { slots }
            }
            .thenCompose { slots ->
                if (!cancelGate.compareAndSet(true, false)) {
                    throw CancellationException("Upload cancelled")
                }
                progress.update("Updating message…", 100, cancellable = false)
                // Re-read the message right before PATCH so concurrent edits are never clobbered.
                backend.getMessage(channelId, messageId).thenCompose { fresh ->
                    requireEditable(fresh)
                    if (fresh.attachmentCount + files.size > MAX_ATTACHMENTS) {
                        throw AttachmentException("A message holds at most $MAX_ATTACHMENTS attachments")
                    }
                    val payload = buildAddedPayload(fresh.attachments.orEmpty(), files, slots)
                    backend.patchMessageAttachments(channelId, messageId, payload)
                }
            }
            .thenApply {
                val count = files.size
                feedback.onSuccess(if (count == 1) "Added 1 attachment" else "Added $count attachments")
            }

        return finishUpload(raceWithAbort(pipeline, abortFuture), handles, progress)
    }

    private fun runReplace(
        channelId: String,
        messageId: String,
        replacedAttachmentId: String,
        file: PickedFile
    ): CompletableFuture<Unit> {
        val handles = listOf(file.handle)
        val cancelGate = AtomicBoolean(true)
        val cancelled = AtomicBoolean()
        val cancelCurrent = AtomicReference<(() -> Unit)?>(null)
        val abortFuture = CompletableFuture<Unit>()
        val progress = feedback.onUploadStart("Uploading ${file.name}") {
            if (cancelGate.compareAndSet(true, false)) {
                cancelled.set(true)
                cancelCurrent.get()?.invoke()
                abortFuture.completeExceptionally(CancellationException("Upload cancelled"))
            }
        }
        val pipeline = backend.getMessage(channelId, messageId)
            .thenCompose { initial ->
                checkNotCancelled(cancelled)
                requireEditable(initial)
                if (initial.attachments.orEmpty().none { it.id == replacedAttachmentId }) {
                    throw AttachmentException("The attachment to replace is no longer on the message")
                }
                backend.createUploadSlots(channelId, listOf(file))
            }
            .thenCompose { slots ->
                checkNotCancelled(cancelled)
                uploadSequentially(listOf(file), slots, cancelled, cancelCurrent, progress).thenApply { slots.first() }
            }
            .thenCompose { slot ->
                if (!cancelGate.compareAndSet(true, false)) {
                    throw CancellationException("Upload cancelled")
                }
                progress.update("Updating message…", 100, cancellable = false)
                // Re-read right before PATCH so other attachments added in the meantime are kept.
                backend.getMessage(channelId, messageId).thenCompose { fresh ->
                    requireEditable(fresh)
                    val existing = fresh.attachments.orEmpty()
                    if (existing.none { it.id == replacedAttachmentId }) {
                        throw AttachmentException("The attachment to replace is no longer on the message")
                    }
                    val payload = buildReplacedPayload(existing, replacedAttachmentId, file, slot)
                    backend.patchMessageAttachments(channelId, messageId, payload)
                }
            }
            .thenApply {
                feedback.onSuccess("Attachment replaced")
            }

        return finishUpload(raceWithAbort(pipeline, abortFuture), handles, progress)
    }

    private fun runRemove(
        channelId: String,
        messageId: String,
        removedAttachmentId: String
    ): CompletableFuture<Unit> {
        return backend.getMessage(channelId, messageId)
            .thenCompose { fresh ->
                requireEditable(fresh)
                val existing = fresh.attachments.orEmpty()
                if (existing.none { it.id == removedAttachmentId }) {
                    throw AttachmentException("The attachment is no longer on the message")
                }
                if (fresh.wouldBeEmptyWithout(removedAttachmentId)) {
                    backend.deleteMessage(channelId, messageId).thenApply {
                        feedback.onSuccess("Message deleted")
                    }
                } else {
                    val remaining = JSONArray()
                    existing.filter { it.id != removedAttachmentId }.forEach { att ->
                        remaining.put(JSONObject().put("id", att.id))
                    }
                    backend.patchMessageAttachments(channelId, messageId, remaining)
                        .thenApply {
                            feedback.onSuccess("Attachment removed")
                        }
                }
            }
            .handle { _, error ->
                if (error != null) reportError(error, changed = true)
            }
    }

    private fun uploadSequentially(
        files: List<PickedFile>,
        slots: List<UploadSlot>,
        cancelled: AtomicBoolean,
        cancelCurrent: AtomicReference<(() -> Unit)?>,
        progress: AttachmentFeedback.UploadHandle
    ): CompletableFuture<Unit> {
        var chain = CompletableFuture.completedFuture(Unit)
        files.forEachIndexed { index, file ->
            val slot = slots[index]
            chain = chain.thenCompose {
                checkNotCancelled(cancelled)
                val label = uploadLabel(file.name, index + 1, files.size)
                progress.update(label, 0, cancellable = true)
                backend.uploadFile(
                    slot = slot,
                    file = file,
                    onProgress = { percent ->
                        if (!cancelled.get()) progress.update(label, percent, cancellable = true)
                    },
                    onCancelHandle = { cancel ->
                        cancelCurrent.set(cancel)
                        if (cancelled.get()) cancel()
                    }
                ).whenComplete { _, _ -> cancelCurrent.set(null) }
            }
        }
        return chain
    }

    private fun raceWithAbort(
        pipeline: CompletableFuture<Unit>,
        abortFuture: CompletableFuture<Unit>
    ): CompletableFuture<Unit> {
        val outcome = CompletableFuture<Unit>()
        pipeline.whenComplete { _, error ->
            if (error != null) outcome.completeExceptionally(error) else outcome.complete(Unit)
        }
        abortFuture.whenComplete { _, error ->
            if (error != null) outcome.completeExceptionally(error)
        }
        return outcome
    }

    private fun finishUpload(
        pipeline: CompletableFuture<Unit>,
        handles: List<String>,
        progress: AttachmentFeedback.UploadHandle
    ): CompletableFuture<Unit> = pipeline.handle { _, error ->
        progress.dismiss()
        runCatching { backend.releaseHandles(handles) }
        if (error != null) reportError(error, changed = true)
    }

    private fun enqueue(
        channelId: String,
        messageId: String,
        work: () -> CompletableFuture<Unit>
    ): CompletableFuture<Unit> {
        val key = "$channelId:$messageId"
        val gate = CompletableFuture<Unit>()
        val next = gate.thenCompose { work() }
        var previous: CompletableFuture<Unit>? = null
        // Keep the map bin lock brief: link futures inside compute, start work outside it.
        queues.compute(key) { _, existing ->
            previous = existing
            next
        }
        next.whenComplete { _, _ -> queues.remove(key, next) }
        val prev = previous
        if (prev == null) {
            gate.complete(Unit)
        } else {
            prev.whenComplete { _, _ -> gate.complete(Unit) }
        }
        return next
    }

    private fun requireEditable(message: TrackedMessage) {
        if (!message.canEditAttachments(currentUserId())) {
            throw AttachmentException("You can't edit attachments on this message")
        }
    }

    private fun checkNotCancelled(cancelled: AtomicBoolean) {
        if (cancelled.get()) throw CancellationException("Upload cancelled")
    }

    private fun reportError(error: Throwable, changed: Boolean) {
        val cause = unwrap(error)
        val text = when (cause) {
            is CancellationException -> "Upload cancelled. Message unchanged."
            is AttachmentException -> {
                val detail = cause.message.orEmpty()
                if (changed) withUnchanged(detail) else detail
            }
            else ->
                if (changed) "Failed to update attachments. Message unchanged." else "Could not open picker."
        }
        if (text.isNotBlank()) feedback.onError(text)
    }

    private fun withUnchanged(detail: String): String {
        val trimmed = detail.trimEnd()
        if (trimmed.isEmpty()) return "Message unchanged."
        return if (trimmed.endsWith(".")) "$trimmed Message unchanged." else "$trimmed. Message unchanged."
    }

    private fun unwrap(error: Throwable): Throwable {
        var current = error
        while (current is CompletionException && current.cause != null) {
            current = current.cause!!
        }
        return current
    }

    private fun uploadLabel(filename: String, index: Int, total: Int): String =
        if (total == 1) "Uploading $filename" else "Uploading $filename ($index/$total)"
}

internal fun buildAddedPayload(
    existing: List<TrackedAttachment>,
    files: List<PickedFile>,
    slots: List<UploadSlot>
): JSONArray = JSONArray().apply {
    existing.forEach { att -> put(JSONObject().put("id", att.id)) }
    files.forEachIndexed { index, file ->
        put(
            JSONObject()
                .put("id", index.toString())
                .put("filename", file.name)
                .put("uploaded_filename", slots[index].uploadFilename)
        )
    }
}

internal fun buildReplacedPayload(
    existing: List<TrackedAttachment>,
    replacedAttachmentId: String,
    file: PickedFile,
    slot: UploadSlot
): JSONArray = JSONArray().apply {
    existing.forEach { att ->
        if (att.id == replacedAttachmentId) {
            put(
                JSONObject()
                    .put("id", "0")
                    .put("filename", file.name)
                    .put("uploaded_filename", slot.uploadFilename)
            )
        } else {
            put(JSONObject().put("id", att.id))
        }
    }
}
