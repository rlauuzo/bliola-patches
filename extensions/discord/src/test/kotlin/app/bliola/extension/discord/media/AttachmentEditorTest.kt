// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.GuestRuntime
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.event.Picked
import app.reseam.discord.phoenix.wire
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONArray
import org.junit.BeforeClass

class AttachmentEditorTest {
    private lateinit var backend: FakeBackend
    private lateinit var feedback: RecordingFeedback
    private lateinit var editor: AttachmentEditor

    @BeforeTest
    fun setUp() {
        backend = FakeBackend()
        feedback = RecordingFeedback()
        editor = AttachmentEditor(
            backend = backend,
            currentUserId = { "user-1" },
            feedback = feedback
        )
    }

    @Test
    fun `adds multiple attachments, preserves concurrent edits before PATCH, and releases handles`() {
        backend.messages["m1"] = TrackedMessage(
            id = "m1",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "hello",
            attachments = listOf(TrackedAttachment("100", "old.png"))
        )
        backend.pickedQueue += listOf(
            PickedFile("picked://p1", "one.jpg", "image/jpeg", 1200),
            PickedFile("picked://p2", "two.mp4", "video/mp4", 4800)
        )
        // Simulate another attachment arriving while uploads are in flight.
        backend.onSecondGetMessage = {
            TrackedMessage(
                id = "m1",
                channelId = "c1",
                authorId = "user-1",
                type = 0,
                content = "hello",
                attachments = listOf(
                    TrackedAttachment("100", "old.png"),
                    TrackedAttachment("101", "concurrent.png")
                )
            )
        }

        editor.addAttachments("c1", "m1", knownAttachmentCount = 1, kind = PickerKind.MEDIA).get(5, TimeUnit.SECONDS)

        assertEquals(listOf(PickerKind.MEDIA to 9), backend.pickCalls)
        assertEquals(listOf("picked://p1", "picked://p2"), backend.releasedHandles)
        assertEquals(1, backend.patchedPayloads.size)
        val patched = backend.patchedPayloads.single()
        assertEquals(4, patched.length())
        assertEquals("100", patched.getJSONObject(0).getString("id"))
        assertEquals("101", patched.getJSONObject(1).getString("id"))
        assertEquals("0", patched.getJSONObject(2).getString("id"))
        assertEquals("one.jpg", patched.getJSONObject(2).getString("filename"))
        assertEquals("cloud/0/one.jpg", patched.getJSONObject(2).getString("uploaded_filename"))
        assertEquals("1", patched.getJSONObject(3).getString("id"))
        assertEquals("two.mp4", patched.getJSONObject(3).getString("filename"))
        assertEquals(listOf("Added 2 attachments"), feedback.successes)
        assertTrue(feedback.errors.isEmpty())
        assertTrue(feedback.allDismissed)
    }

    @Test
    fun `replaces an attachment at its exact original position`() {
        backend.messages["m2"] = TrackedMessage(
            id = "m2",
            channelId = "c1",
            authorId = "user-1",
            type = 19,
            content = "",
            attachments = listOf(
                TrackedAttachment("201", "first.png"),
                TrackedAttachment("202", "second.png"),
                TrackedAttachment("203", "third.png")
            )
        )
        backend.pickedQueue += listOf(PickedFile("picked://p9", "replacement.jpg", "image/jpeg", 900))

        editor.replaceAttachment("c1", "m2", replacedAttachmentId = "202").get(5, TimeUnit.SECONDS)

        val patched = backend.patchedPayloads.single()
        assertEquals(3, patched.length())
        assertEquals("201", patched.getJSONObject(0).getString("id"))
        assertEquals("0", patched.getJSONObject(1).getString("id"))
        assertEquals("replacement.jpg", patched.getJSONObject(1).getString("filename"))
        assertEquals("cloud/0/replacement.jpg", patched.getJSONObject(1).getString("uploaded_filename"))
        assertEquals("203", patched.getJSONObject(2).getString("id"))
        assertEquals(listOf("Attachment replaced"), feedback.successes)
        assertEquals(listOf("picked://p9"), backend.releasedHandles)
    }

    @Test
    fun `refuses replacement when the attachment is no longer on the message`() {
        backend.messages["m3"] = TrackedMessage(
            id = "m3",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "caption",
            attachments = listOf(TrackedAttachment("301", "other.png"))
        )
        backend.pickedQueue += listOf(PickedFile("picked://p3", "new.png", "image/png", 500))

        editor.replaceAttachment("c1", "m3", replacedAttachmentId = "999").get(5, TimeUnit.SECONDS)

        assertTrue(backend.patchedPayloads.isEmpty())
        assertEquals(listOf("picked://p3"), backend.releasedHandles)
        assertEquals(listOf("The attachment to replace is no longer on the message. Message unchanged."), feedback.errors)
        assertTrue(feedback.allDismissed)
    }

    @Test
    fun `releases all handles, dismisses progress, and skips PATCH when the second of two uploads fails`() {
        backend.messages["m_fail2"] = TrackedMessage(
            id = "m_fail2",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "hi",
            attachments = emptyList()
        )
        backend.pickedQueue += listOf(
            PickedFile("picked://ok1", "first.jpg", "image/jpeg", 100),
            PickedFile("picked://bad2", "second.mp4", "video/mp4", 9_999_999)
        )
        backend.uploadHandler = { _, file, _, _ ->
            if (file.name == "second.mp4") {
                CompletableFuture.failedFuture(AttachmentException("second.mp4 is over your upload limit."))
            } else {
                CompletableFuture.completedFuture(Unit)
            }
        }

        editor.addAttachments("c1", "m_fail2").get(5, TimeUnit.SECONDS)

        assertTrue(backend.patchedPayloads.isEmpty())
        assertEquals(listOf("picked://ok1", "picked://bad2"), backend.releasedHandles)
        // Notice no doubled period ("..").
        assertEquals(listOf("second.mp4 is over your upload limit. Message unchanged."), feedback.errors)
        assertTrue(feedback.allDismissed)
    }

    @Test
    fun `deletes the message when removing its sole attachment and text is empty`() {
        backend.messages["m4"] = TrackedMessage(
            id = "m4",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "",
            attachments = listOf(TrackedAttachment("401", "only.jpg"))
        )

        editor.removeAttachment("c1", "m4", removedAttachmentId = "401").get(5, TimeUnit.SECONDS)

        assertEquals(listOf("c1" to "m4"), backend.deletedMessages)
        assertTrue(backend.patchedPayloads.isEmpty())
        assertEquals(listOf("Message deleted"), feedback.successes)
    }

    @Test
    fun `patches instead of deleting if text was added before confirming removal`() {
        backend.messages["m5"] = TrackedMessage(
            id = "m5",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "now has text",
            attachments = listOf(TrackedAttachment("501", "only.jpg"))
        )

        editor.removeAttachment("c1", "m5", removedAttachmentId = "501").get(5, TimeUnit.SECONDS)

        assertTrue(backend.deletedMessages.isEmpty())
        assertEquals(0, backend.patchedPayloads.single().length())
        assertEquals(listOf("Attachment removed"), feedback.successes)
    }

    @Test
    fun `rejects adding attachments when message already has 10 attachments or is a forward`() {
        editor.addAttachments("c1", "m6", knownAttachmentCount = 10).get(5, TimeUnit.SECONDS)
        assertTrue(backend.pickCalls.isEmpty())
        assertEquals(listOf("A message holds at most 10 attachments"), feedback.errors)

        feedback.errors.clear()
        backend.messages["m7"] = TrackedMessage(
            id = "m7",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            hasSnapshots = true,
            content = "",
            attachments = emptyList()
        )
        backend.pickedQueue += listOf(PickedFile("picked://p7", "x.png", "image/png", 100))

        editor.addAttachments("c1", "m7", knownAttachmentCount = 0).get(5, TimeUnit.SECONDS)
        assertTrue(backend.patchedPayloads.isEmpty())
        assertEquals(listOf("picked://p7"), backend.releasedHandles)
        assertEquals(listOf("You can't edit attachments on this message. Message unchanged."), feedback.errors)
    }

    @Test
    fun `cancelling an in-flight upload cancels the backend upload, releases handles, and leaves message unchanged`() {
        backend.messages["m8"] = TrackedMessage(
            id = "m8",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "hi",
            attachments = emptyList()
        )
        backend.pickedQueue += listOf(PickedFile("picked://p8", "big.mp4", "video/mp4", 9999))
        val uploadGate = CompletableFuture<Unit>()
        var backendCancelled = false
        backend.uploadHandler = { _, _, _, onCancelHandle ->
            onCancelHandle {
                backendCancelled = true
                uploadGate.completeExceptionally(CancellationException("Upload cancelled"))
            }
            uploadGate
        }

        val job = editor.addAttachments("c1", "m8")
        feedback.lastCancelAction!!.invoke()
        job.get(5, TimeUnit.SECONDS)

        assertTrue(backendCancelled)
        assertTrue(backend.patchedPayloads.isEmpty())
        assertEquals(listOf("picked://p8"), backend.releasedHandles)
        assertEquals(listOf("Upload cancelled. Message unchanged."), feedback.errors)
        assertTrue(feedback.allDismissed)
    }

    @Test
    fun `cancelling while an earlier request is hung immediately aborts, dismisses progress, and unblocks queue`() {
        backend.messages["m_hang"] = TrackedMessage(
            id = "m_hang",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "hi",
            attachments = emptyList()
        )
        backend.pickedQueue += listOf(PickedFile("picked://h1", "first.jpg", "image/jpeg", 100))
        backend.pickedQueue += listOf(PickedFile("picked://h2", "second.jpg", "image/jpeg", 100))

        val neverReplyingGet = CompletableFuture<TrackedMessage>()
        var calls = 0
        backend.getHandler = { _, msgId ->
            calls++
            if (calls == 1) neverReplyingGet else CompletableFuture.completedFuture(backend.messages[msgId]!!)
        }

        val hungJob = editor.addAttachments("c1", "m_hang")
        val queuedJob = editor.addAttachments("c1", "m_hang")

        // User taps Cancel even though the first GET never got a reply.
        feedback.lastCancelAction!!.invoke()

        CompletableFuture.allOf(hungJob, queuedJob).get(5, TimeUnit.SECONDS)

        // First edit aborted cleanly, second edit unblocked and succeeded.
        assertEquals(listOf("picked://h1", "picked://h2"), backend.releasedHandles)
        assertEquals(1, backend.patchedPayloads.size)
        assertEquals("second.jpg", backend.patchedPayloads.single().getJSONObject(0).getString("filename"))
        assertEquals(listOf("Upload cancelled. Message unchanged."), feedback.errors)
        assertEquals(listOf("Added 1 attachment"), feedback.successes)
        assertTrue(feedback.allDismissed)
    }

    @Test
    fun `disables cancel once Updating message starts and ignores late cancel taps`() {
        backend.messages["m_patch"] = TrackedMessage(
            id = "m_patch",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "hi",
            attachments = emptyList()
        )
        backend.pickedQueue += listOf(PickedFile("picked://p_late", "pic.jpg", "image/jpeg", 200))
        val patchGate = CompletableFuture<TrackedMessage>()
        backend.patchHandler = { ch, msgId, payload ->
            backend.patchedPayloads += payload
            patchGate
        }

        val job = editor.addAttachments("c1", "m_patch")
        // Updating message update must set cancellable = false.
        val updatingEvent = feedback.updates.last { it.first == "Updating message…" }
        assertFalse(updatingEvent.third, "Cancel action should be dropped during Updating message…")

        // A late cancel broadcast arriving during PATCH is ignored.
        feedback.lastCancelAction!!.invoke()
        patchGate.complete(TrackedMessage("m_patch", "c1"))
        job.get(5, TimeUnit.SECONDS)

        assertEquals(listOf("Added 1 attachment"), feedback.successes)
        assertTrue(feedback.errors.isEmpty())
        assertTrue(feedback.allDismissed)
    }

    @Test
    fun `serializes two concurrent edits on the same message`() {
        backend.messages["m9"] = TrackedMessage(
            id = "m9",
            channelId = "c1",
            authorId = "user-1",
            type = 0,
            content = "serial",
            attachments = emptyList()
        )
        backend.pickedQueue += listOf(PickedFile("picked://a", "a.jpg", "image/jpeg", 100))
        backend.pickedQueue += listOf(PickedFile("picked://b", "b.jpg", "image/jpeg", 100))

        val firstUploadGate = CompletableFuture<Unit>()
        val events = CopyOnWriteArrayList<String>()
        backend.uploadHandler = { _, file, _, _ ->
            events += "start:${file.name}"
            if (file.name == "a.jpg") firstUploadGate else CompletableFuture.completedFuture(Unit)
        }

        val first = editor.addAttachments("c1", "m9")
        val second = editor.addAttachments("c1", "m9")

        assertEquals(listOf("start:a.jpg"), events)
        firstUploadGate.complete(Unit)
        CompletableFuture.allOf(first, second).get(5, TimeUnit.SECONDS)

        assertEquals(listOf("start:a.jpg", "start:b.jpg"), events)
        assertEquals(2, backend.patchedPayloads.size)
    }

    @Test
    fun `parses Picked record files array and CreateMessageAttachments response formats`() {
        fun bridgeRecord(vararg entries: Pair<String, WireValue>) = WireValue.Record(
            entries.associateTo(LinkedHashMap()) { (name, value) -> GuestRuntime.bridgeId(name)!! to value }
        )

        val fileRecord = bridgeRecord(
            "handle" to wire("picked://p42"),
            "name" to wire("photo.jpg"),
            "mime" to wire("image/jpeg"),
            "size" to wire(12345L)
        )
        val pickedRecord = bridgeRecord(
            "id" to wire(7),
            "files" to WireValue.Array(listOf(fileRecord))
        )
        val parsed = parsePickedFiles(Picked(pickedRecord))
        assertEquals(listOf(PickedFile("picked://p42", "photo.jpg", "image/jpeg", 12345L)), parsed)

        val slotsFromObject = parseUploadSlots(
            """{"attachments":[{"id":1,"upload_url":"https://u/1","upload_filename":"f/1"},{"id":0,"upload_url":"https://u/0","upload_filename":"f/0"}]}""",
            expectedCount = 2
        )
        assertEquals(listOf("https://u/0", "https://u/1"), slotsFromObject.map { it.uploadUrl })

        val slotsFromArray = parseUploadSlots(
            """[{"id":"0","upload_url":"https://u/0","upload_filename":"f/0"}]""",
            expectedCount = 1
        )
        assertEquals("f/0", slotsFromArray.single().uploadFilename)

        assertFailsWith<AttachmentException> {
            parseUploadSlots("""{"attachments":[]}""", expectedCount = 1)
        }
    }

    @Test
    fun `maps Discord API error codes and attachment media types accurately`() {
        assertEquals(
            "video.mp4 is over your upload limit",
            mapDiscordError(400, """{"code":40005,"message":"Request entity too large"}""", "video.mp4").message
        )
        assertEquals(
            "A file is over your upload limit",
            mapDiscordError(413, """{}""", filenameHint = null).message
        )
        assertEquals(
            "You can't edit this message anymore",
            mapDiscordError(403, """{"code":50013,"message":"Missing Permissions"}""").message
        )
        assertEquals(
            "You don't have permission to attach files here",
            mapDiscordError(
                403,
                """{"code":50013,"message":"Missing Permissions"}""",
                forbiddenMessage = "You don't have permission to attach files here"
            ).message
        )
        assertEquals(
            "Message was deleted",
            mapDiscordError(404, """{"code":10008,"message":"Unknown Message"}""").message
        )
        assertEquals(
            "Discord is having trouble, try again",
            mapDiscordError(503, """{}""").message
        )

        assertTrue(TrackedAttachment("1", "photo.jpg", "image/jpeg").isMedia)
        assertTrue(TrackedAttachment("2", "clip.mp4", null).isMedia)
        assertFalse(TrackedAttachment("3", "report.pdf", "application/pdf").isMedia)
        assertFalse(TrackedAttachment("4", "archive.zip", null).isMedia)
    }

    private class FakeBackend : AttachmentBackend {
        val messages = HashMap<String, TrackedMessage>()
        val pickedQueue = ArrayDeque<List<PickedFile>>()
        val pickCalls = mutableListOf<Pair<PickerKind, Int>>()
        val releasedHandles = CopyOnWriteArrayList<String>()
        val patchedPayloads = CopyOnWriteArrayList<JSONArray>()
        val deletedMessages = CopyOnWriteArrayList<Pair<String, String>>()
        var onSecondGetMessage: (() -> TrackedMessage)? = null
        var getHandler: ((String, String) -> CompletableFuture<TrackedMessage>)? = null
        var uploadHandler: ((UploadSlot, PickedFile, (Int) -> Unit, (() -> Unit) -> Unit) -> CompletableFuture<Unit>)? = null
        var patchHandler: ((String, String, JSONArray) -> CompletableFuture<TrackedMessage>)? = null
        private var getCount = 0

        override fun pickFiles(kind: PickerKind, max: Int): CompletableFuture<List<PickedFile>> {
            pickCalls += kind to max
            return CompletableFuture.completedFuture(pickedQueue.removeFirstOrNull().orEmpty())
        }

        override fun releaseHandles(handles: List<String>) {
            releasedHandles += handles
        }

        override fun getMessage(channelId: String, messageId: String): CompletableFuture<TrackedMessage> {
            getHandler?.let { return it(channelId, messageId) }
            getCount++
            val msg = if (getCount == 2 && onSecondGetMessage != null) {
                onSecondGetMessage!!.invoke()
            } else {
                messages[messageId] ?: return CompletableFuture.failedFuture(AttachmentException("Message was deleted"))
            }
            return CompletableFuture.completedFuture(msg)
        }

        override fun createUploadSlots(channelId: String, files: List<PickedFile>): CompletableFuture<List<UploadSlot>> {
            val slots = files.mapIndexed { i, f -> UploadSlot(i.toString(), "https://upload/$i", "cloud/$i/${f.name}") }
            return CompletableFuture.completedFuture(slots)
        }

        override fun uploadFile(
            slot: UploadSlot,
            file: PickedFile,
            onProgress: (Int) -> Unit,
            onCancelHandle: (() -> Unit) -> Unit
        ): CompletableFuture<Unit> {
            uploadHandler?.let { return it(slot, file, onProgress, onCancelHandle) }
            onProgress(50)
            onProgress(100)
            return CompletableFuture.completedFuture(Unit)
        }

        override fun patchMessageAttachments(
            channelId: String,
            messageId: String,
            attachments: JSONArray
        ): CompletableFuture<TrackedMessage> {
            patchHandler?.let { return it(channelId, messageId, attachments) }
            patchedPayloads += attachments
            val updated = (messages[messageId] ?: TrackedMessage(messageId, channelId))
                .copy(editedTimestamp = "2026-12-16T15:00:00.000000+00:00")
            messages[messageId] = updated
            return CompletableFuture.completedFuture(updated)
        }

        override fun deleteMessage(channelId: String, messageId: String): CompletableFuture<Unit> {
            deletedMessages += channelId to messageId
            messages.remove(messageId)
            return CompletableFuture.completedFuture(Unit)
        }
    }

    private class RecordingFeedback : AttachmentFeedback {
        val successes = CopyOnWriteArrayList<String>()
        val errors = CopyOnWriteArrayList<String>()
        val updates = CopyOnWriteArrayList<Triple<String, Int, Boolean>>()
        var lastCancelAction: (() -> Unit)? = null
        private var activeHandles = 0
        val allDismissed get() = activeHandles == 0

        override fun onUploadStart(title: String, onCancel: () -> Unit): AttachmentFeedback.UploadHandle {
            activeHandles++
            lastCancelAction = onCancel
            return object : AttachmentFeedback.UploadHandle {
                private var dismissed = false
                override fun update(title: String, percent: Int, cancellable: Boolean) {
                    updates += Triple(title, percent, cancellable)
                }

                override fun dismiss() {
                    if (!dismissed) {
                        dismissed = true
                        activeHandles--
                    }
                }
            }
        }

        override fun onSuccess(message: String) {
            successes += message
        }

        override fun onError(message: String) {
            errors += message
        }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
        }
    }
}
