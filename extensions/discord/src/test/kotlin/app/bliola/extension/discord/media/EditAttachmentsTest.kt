// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.record
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.BeforeClass

private const val SEND_NODE = 5
private const val SEND_ID = 7
private const val MESSAGES = "https://discord.com/api/v9/channels/500/messages"

class EditAttachmentsTest {
    private val tasks = ArrayDeque<() -> Unit>()

    /** The requests the patch made on its own, in order. */
    private val requests = mutableListOf<Networking.Request>()
    private val answers = mutableListOf<Http>()
    private var messageOnServer = """{"id":"2001","content":"hi","attachments":[{"id":"81","filename":"old.jpg"}]}"""
    private var patchStatus = 200

    @BeforeTest
    fun setUp() {
        current = this
        board.set(attachSwitch, true)
        EditedMessage.resetForTest()
        LongPressedMessage.resetForTest()
        Views.reset()
        EditedMessage.schedule = { _, task -> tasks += task }
    }

    @AfterTest
    fun tearDown() {
        current = null
        EditedMessage.resetForTest()
    }

    @Test
    fun `sends the files waiting after an edit and adds them to the edited message`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")

        runNextTask()
        val presses = pressesSent()
        messageBox(editing = false, waitingFiles = 1)
        runNextTask()
        assertEquals(listOf(SEND_NODE), presses())

        val (forwarded, reply) = sendFiles(content = "")
        assertFalse(forwarded, "The send of the waiting files must not create a new message")
        val (read, patch) = requests
        assertEquals("GET", read.method)
        assertTrue(read.url.startsWith("$MESSAGES?"), read.url)
        assertTrue("around=2001" in read.url && "limit=1" in read.url, read.url)
        assertEquals("PATCH" to "$MESSAGES/2001", patch.method to patch.url)
        val attachments = JSONObject(patch.payload.decodeToString()).getJSONArray("attachments")
        assertEquals(listOf("81", "0"), (0 until attachments.length()).map { attachments.getJSONObject(it).getString("id") })
        assertEquals("up/new.jpg", attachments.getJSONObject(1).getString("uploaded_filename"))

        assertEquals(200, assertNotNull(reply).status)
        val answered = JSONObject(reply.payload.decodeToString())
        assertEquals("2001", answered.getString("id"))
        assertEquals("nonce-1", answered.getString("nonce"))

        // The added file shows from its picked copy until Discord reloads the message, and still names it.
        Views.reset()
        val row = ViewBatch()
            .create(1, "view", props("accessibilityId" to wire("message-row")))
            .create(2, "image", props("uri" to wire("picked://p100")))
            .children(1, listOf(2))
            .bytes()
        Views.render(row, row.size)
        assertEquals("2001", LongPressedMessage.ofRow(Views.all(view { accessibilityId("message-row") }).single()))
    }

    @Test
    fun `leaves the files waiting when a draft comes back into the message box`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")

        val presses = pressesSent()
        messageBox(editing = false, waitingFiles = 1, text = "draft")
        runNextTask()
        assertEquals(emptyList(), presses())

        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `lets sends through when no edit left files waiting`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 0)
        fire(send(), "press")

        assertTrue(tasks.isEmpty())
        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `lets the send through when it is too late or carries text`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        var now = 0L
        EditedMessage.clock = { now }
        fire(send(), "press")

        assertTrue(sendFiles(content = "a caption").first)

        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        now += 121_000L
        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `fails the send instead of posting the files when the message is gone`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        messageOnServer = """{"id":"2002","attachments":[]}"""

        val (forwarded, reply) = sendFiles(content = "")

        assertFalse(forwarded)
        assertEquals(502, assertNotNull(reply).status)
        assertEquals(listOf("GET"), requests.map { it.method })
    }

    @Test
    fun `fails the send instead of posting the files when Discord rejects the edit`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        patchStatus = 400

        val (forwarded, reply) = sendFiles(content = "")

        assertFalse(forwarded)
        assertEquals(502, assertNotNull(reply).status)
        assertEquals(listOf("GET", "PATCH"), requests.map { it.method })
    }

    @Test
    fun `sends nothing for an edit that was cancelled after Save`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        fire(Views.all(view { accessibilityId("composer.context.cancel") }).single(), "press")

        val presses = pressesSent()
        messageBox(editing = false, waitingFiles = 1)
        runNextTask()

        assertEquals(emptyList(), presses())
        assertTrue(sendFiles(content = "").first)
    }

    @Test
    fun `presses Send once when Save is tapped twice`() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        fire(send(), "press")

        assertEquals(1, tasks.size)
    }

    @Test
    fun `leaves a reply with a file to Discord after an edit was left open`() {
        startEditing("2001")
        // A reply's banner shows the same cancel button as an edit's.
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")

        assertTrue(sendFiles(content = "", replyTo = "1999").first)

        val presses = pressesSent()
        messageBox(editing = false, waitingFiles = 0)
        runNextTask()
        assertEquals(emptyList(), presses())
        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `leaves sends alone while the switch is off`() {
        board.set(attachSwitch, false)
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")

        assertTrue(tasks.isEmpty())
        assertTrue(sendFiles(content = "").first)
    }

    @Test
    fun `adds the files when they fill the edited message up to ten`() {
        LongPressedMessage.record(messageWithFiles(id = "2001", count = 8))
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 2)
        fire(send(), "press")

        assertFalse(sendFiles(content = "").first)
        assertEquals(listOf("GET", "PATCH"), requests.map { it.method })
    }

    @Test
    fun `sends the files as a new message when they would not fit on the edited message`() {
        LongPressedMessage.record(messageWithFiles(id = "2001", count = 9))
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 2)
        fire(send(), "press")

        val presses = pressesSent()
        messageBox(editing = false, waitingFiles = 2)
        runNextTask()
        assertEquals(listOf(SEND_NODE), presses())

        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    private fun messageWithFiles(id: String, count: Int): JSONObject {
        val files = JSONArray()
        repeat(count) { files.put(JSONObject().put("id", "9$it")) }
        return JSONObject().put("id", id).put("attachments", files)
    }

    private fun startEditing(messageId: String) {
        LongPressedMessage.remember(messageId)
        val bytes = ViewBatch()
            .create(1, "view", props("accessibilityId" to wire("message.actions.edit"), "on" to presses))
            .bytes()
        Views.render(bytes, bytes.size)
        fire(Views.all(view { accessibilityId("message.actions.edit") }).single(), "press")
    }

    /** The message box as Discord draws it, with a file the picker staged and, while editing, the banner's cancel. */
    private fun messageBox(editing: Boolean, waitingFiles: Int, text: String = "") {
        Views.reset()
        val batch = ViewBatch()
            .create(1, "view", props("accessibilityId" to wire("chat-input-container")))
            .create(4, "input", props("accessibilityId" to wire("composer"), "value" to wire(text)))
            .create(SEND_NODE, "view", props("accessibilityId" to wire("send"), "on" to presses))
        // Staged images as Discord draws them: a preview of each picked file that offers Remove Attachment.
        val remove = WireValue.Array(listOf(record("name" to wire("remove"), "label" to wire("Remove Attachment"))))
        val files = (0 until waitingFiles).map { 100 + it }
        files.forEach { batch.create(it, "image", props("uri" to wire("picked://p$it"), "accessibilityActions" to remove)) }
        if (editing) batch.create(3, "view", props("accessibilityId" to wire("composer.context.cancel"), "on" to presses))
        val bytes = batch
            .children(1, files + listOfNotNull(3.takeIf { editing }) + listOf(4, SEND_NODE))
            .bytes()
        Views.render(bytes, bytes.size)
    }

    /**
     * Discord's send of the waiting files, with the server answering each request the patch makes. Returns whether
     * the send went on to Discord's server, and the answer Discord got back.
     */
    private fun sendFiles(content: String, replyTo: String? = null): Pair<Boolean, Http?> {
        val frames = ArrayDeque<ByteArray>()
        var forwarded: Boolean? = null
        var depth = 0
        // The patch's own requests go out while Discord's send is still being handled, so only the outer call counts.
        Phoenix.connect(enqueue = { frames += it }, call = { frame ->
            depth++
            Host.invoke(frame).also {
                depth--
                if (depth == 0 && forwarded == null) forwarded = it != null
            }
        })
        val body = JSONObject()
            .put("content", content)
            .put("nonce", "nonce-1")
            .put("attachments", JSONArray().put(JSONObject("""{"id":"0","filename":"new.jpg","uploaded_filename":"up/new.jpg"}""")))
        if (replyTo != null) body.put("message_reference", JSONObject().put("message_id", replyTo))
        Host.call(
            Networking.Request,
            Networking.Request(SEND_ID, "POST", MESSAGES, listOf("Authorization" to "token"), payload = body.toString().toByteArray())
        )
        var answered = 0
        while (true) {
            val frame = frames.removeFirstOrNull()
            if (frame != null) {
                FakeDiscord.deliver(frame)
                continue
            }
            val request = requests.getOrNull(answered++) ?: break
            val answer = if (request.method == "GET") "[$messageOnServer]" else messageOnServer
            val status = if (request.method == "PATCH") patchStatus else 200
            Host.send(Http(id = request.id, status = status, payload = answer.toByteArray()))
        }
        return (forwarded ?: false) to answers.lastOrNull { it.id == SEND_ID }
    }

    private fun runNextTask() = tasks.removeFirst().invoke()

    private fun send(): View = Views.all(view { accessibilityId("send") }).single()

    /** The views Discord is told were pressed, from this call on. */
    private fun pressesSent(): () -> List<Int> {
        val frames = mutableListOf<ByteArray>()
        Views.connect { frames += it }
        return { frames.flatMap { ViewBatch.eventNodes(it, FakeDiscord.VIEW_PROPS.indexOf("press")) } }
    }

    private fun fire(target: View, event: String) {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(target, event, WireValue.Record())
        Views.dispatch(frame)
    }

    private val presses = WireValue.Array(listOf(wire("press")))

    private fun props(vararg entries: Pair<String, WireValue>): Map<Int, WireValue> =
        entries.associate { (name, value) -> FakeDiscord.VIEW_PROPS.indexOf(name) to value }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private var current: EditAttachmentsTest? = null
        private lateinit var attachSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            attachSwitch = board.add("addAttachmentsWhenEditing", "Media", "Attach files when editing", "", default = true, Applies.AT_ONCE)
                .also(::addAttachmentsWhenEditing)
            Phoenix.ungated {
                Host.on(Networking.Request) { request ->
                    if (Host.isOwn(request.id)) current?.requests?.add(request)
                    true
                }
                Host.onEvent(Http) { http -> current?.answers?.add(http) }
            }
        }
    }
}
