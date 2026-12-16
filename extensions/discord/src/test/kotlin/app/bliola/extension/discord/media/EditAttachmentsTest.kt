// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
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

    @BeforeTest
    fun setUp() {
        current = this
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
        messageBox(editing = true, waitingFile = true)
        fire(send(), "press")

        runNextTask()
        val presses = pressesSent()
        messageBox(editing = false, waitingFile = true)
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
    }

    @Test
    fun `leaves the files waiting when a draft comes back into the message box`() {
        startEditing("2001")
        messageBox(editing = true, waitingFile = true)
        fire(send(), "press")

        val presses = pressesSent()
        messageBox(editing = false, waitingFile = true, text = "draft")
        runNextTask()
        assertEquals(emptyList(), presses())

        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `lets sends through when no edit left files waiting`() {
        startEditing("2001")
        messageBox(editing = true, waitingFile = false)
        fire(send(), "press")

        assertTrue(tasks.isEmpty())
        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `lets the send through when it is too late or carries text`() {
        startEditing("2001")
        messageBox(editing = true, waitingFile = true)
        var now = 0L
        EditedMessage.clock = { now }
        fire(send(), "press")

        assertTrue(sendFiles(content = "a caption").first)

        fire(send(), "press")
        now += 121_000L
        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `fails the send instead of posting the files when the message is gone`() {
        startEditing("2001")
        messageBox(editing = true, waitingFile = true)
        fire(send(), "press")
        messageOnServer = """{"id":"2002","attachments":[]}"""

        val (forwarded, reply) = sendFiles(content = "")

        assertFalse(forwarded)
        assertEquals(502, assertNotNull(reply).status)
        assertEquals(listOf("GET"), requests.map { it.method })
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
    private fun messageBox(editing: Boolean, waitingFile: Boolean, text: String = "") {
        Views.reset()
        val batch = ViewBatch()
            .create(1, "view", props("accessibilityId" to wire("chat-input-container")))
            .create(4, "input", props("accessibilityId" to wire("composer"), "value" to wire(text)))
            .create(SEND_NODE, "view", props("accessibilityId" to wire("send"), "on" to presses))
        if (waitingFile) batch.create(2, "image", props("uri" to wire("picked://p1")))
        if (editing) batch.create(3, "view", props("accessibilityId" to wire("composer.context.cancel"), "on" to presses))
        val bytes = batch
            .children(1, listOfNotNull(2.takeIf { waitingFile }, 3.takeIf { editing }, 4, SEND_NODE))
            .bytes()
        Views.render(bytes, bytes.size)
    }

    /**
     * Discord's send of the waiting files, with the server answering each request the patch makes. Returns whether
     * the send went on to Discord's server, and the answer Discord got back.
     */
    private fun sendFiles(content: String): Pair<Boolean, Http?> {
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
            Host.send(Http(id = request.id, status = 200, payload = answer.toByteArray()))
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

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            board.add("addAttachmentsWhenEditing", "Media", "Attach files when editing", "", default = true, Applies.AT_ONCE)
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
