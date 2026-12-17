// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.OwnCalls
import app.bliola.extension.discord.phoenix.SameFrame
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Clipboard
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

private const val EDIT_NODE = 1
private const val COPY_LINK_NODE = 2
private const val SEND_NODE = 5
private const val SEND_ID = 7
private const val MESSAGES = "https://discord.com/api/v9/channels/500/messages"
private val PRESS = FakeDiscord.VIEW_PROPS.indexOf("press")

class EditAttachmentsTest {
    private val tasks = ArrayDeque<() -> Unit>()

    /** The requests the patch made on its own, in order. */
    private val requests = mutableListOf<Networking.Request>()
    private val answers = mutableListOf<Http>()

    /** What Discord's copies put on the clipboard, in order. */
    private val clipboard = mutableListOf<String>()
    private var messageOnServer = """{"id":"2001","content":"hi","attachments":[{"id":"81","filename":"old.jpg"}]}"""
    private var patchStatus = 200

    @BeforeTest
    fun setUp() {
        current = this
        board.set(attachSwitch, true)
        EditedMessage.resetForTest()
        AttachmentCounts.resetForTest()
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
    }

    @Test
    fun `presses Copy Message Link along with Edit Message and keeps the link it copies off the clipboard`() {
        assertEquals(listOf(COPY_LINK_NODE, EDIT_NODE), startEditing("2001"))
        assertEquals(emptyList(), clipboard)
    }

    @Test
    fun `lets copies the patch did not ask for reach the clipboard`() {
        copyLink(link("1999"))
        startEditing("2001")
        copyLink(link("2002"))

        assertEquals(listOf(link("1999"), link("2002")), clipboard)
    }

    @Test
    fun `takes no message from a link copied long after the Edit Message tap`() {
        var now = 0L
        EditedMessage.clock = { now }
        tapEdit()
        now += 2_000
        copyLink(link("2001"))
        assertEquals(listOf(link("2001")), clipboard)

        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun `leaves the files to Discord when the action sheet has no Copy Message Link`() {
        assertEquals(listOf(EDIT_NODE), tapEdit(copyLinkRow = false))

        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun `hides the banner Discord shows for the link it copied and no other`() {
        var now = 0L
        EditedMessage.clock = { now }
        assertFalse(bannerHidden(50))

        startEditing("2001")
        assertTrue(bannerHidden(51))
        now += 2_000
        assertFalse(bannerHidden(52))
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
        AttachmentCounts.record(messageWithFiles(id = "2001", count = 8))
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 2)
        fire(send(), "press")

        assertFalse(sendFiles(content = "").first)
        assertEquals(listOf("GET", "PATCH"), requests.map { it.method })
    }

    @Test
    fun `sends the files as a new message when they would not fit on the edited message`() {
        AttachmentCounts.record(messageWithFiles(id = "2001", count = 9))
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

    @Test
    fun `leaves a later send of the user's alone when the patch's own send never came`() {
        saveEdit()
        // The user cancels the upload, so the send the patch pressed never comes. Then they send a new file.
        messageBox(editing = false, waitingFiles = 1)
        fire(send(), "press")

        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `leaves a later send from the photo grid alone when the patch's own send never came`() {
        saveEdit()
        messageBox(editing = false, waitingFiles = 1, photoGrid = true)
        fire(Views.all(view { accessibilityId("mk-send-fab") }).single(), "press")

        assertTrue(sendFiles(content = "").first)
        assertEquals(emptyList(), requests)
    }

    @Test
    fun `takes over only a send in the edited message's channel`() {
        saveEdit()

        assertTrue(sendFiles(content = "", channel = "600").first)
        assertEquals(emptyList(), requests)
        assertFalse(sendFiles(content = "").first)
        assertEquals(listOf("GET", "PATCH"), requests.map { it.method })
    }

    @Test
    fun `posts the files as a new message when they would take the edited message past ten`() {
        messageOnServer = messageWithFiles(id = "2001", count = 10).toString()
        saveEdit()

        val (forwarded, reply) = sendFiles(content = "")
        assertFalse(forwarded)
        assertEquals(listOf("GET", "POST $MESSAGES"), requests.map { if (it.method == "GET") it.method else "${it.method} ${it.url}" })
        val posted = JSONObject(requests[1].payload.decodeToString())
        assertEquals("up/new.jpg", posted.getJSONArray("attachments").getJSONObject(0).getString("uploaded_filename"))
        assertEquals(200, assertNotNull(reply).status)
        assertEquals("nonce-1", JSONObject(reply.payload.decodeToString()).getString("nonce"))
    }

    /** Saves an edit of 2001 with a file waiting, and lets the patch press Send once edit mode closes. */
    private fun saveEdit() {
        startEditing("2001")
        messageBox(editing = true, waitingFiles = 1)
        fire(send(), "press")
        val presses = pressesSent()
        messageBox(editing = false, waitingFiles = 1)
        runNextTask()
        assertEquals(listOf(SEND_NODE), presses())
    }

    private fun messageWithFiles(id: String, count: Int): JSONObject {
        val files = JSONArray()
        repeat(count) { files.put(JSONObject().put("id", "9$it")) }
        return JSONObject().put("id", id).put("attachments", files)
    }

    /** Taps Edit Message for [messageId], and returns the views Phoenix is told were pressed. */
    private fun startEditing(messageId: String): List<Int> {
        val pressed = tapEdit()
        if (COPY_LINK_NODE in pressed) copyLink(link(messageId))
        return pressed
    }

    /** Taps Edit Message in a message's action sheet, and returns the views Phoenix is told were pressed. */
    private fun tapEdit(copyLinkRow: Boolean = true): List<Int> {
        val sheet = ViewBatch().create(EDIT_NODE, "view", props("accessibilityId" to wire("message.actions.edit"), "on" to presses))
        if (copyLinkRow) sheet.create(COPY_LINK_NODE, "view", props("accessibilityId" to wire("message.actions.copy_link"), "on" to presses))
        val bytes = sheet.bytes()
        Views.render(bytes, bytes.size)
        val sent = fire(Views.all(view { accessibilityId("message.actions.edit") }).single(), "press")
        return sent?.let { ViewBatch.eventNodes(it, PRESS) }.orEmpty()
    }

    /** Discord copies [text], which reaches the clipboard unless the patch keeps it off. */
    private fun copyLink(text: String) {
        val copy = FakeDiscord.phoenixCall(Clipboard.SetString, Clipboard.SetString(text.toByteArray()))
        if (Host.invoke(copy) != null) clipboard += text
    }

    private fun link(messageId: String) = "https://discord.com/channels/400/500/$messageId"

    /** Whether Phoenix draws what banner [node] holds hidden. */
    private fun bannerHidden(node: Int): Boolean {
        val content = node + 1_000
        val bytes = ViewBatch().create(node, "banner", props()).create(content, "view", props()).children(node, listOf(content)).bytes()
        return ViewBatch.props(Views.render(bytes, bytes.size))[content]?.get(FakeDiscord.VIEW_PROPS.indexOf("hidden")) == wire(true)
    }

    /**
     * The message box as Discord draws it, with a file the picker staged and, while editing, the banner's cancel. While
     * the photo grid is open, Discord draws its Send as `mk-send-fab`.
     */
    private fun messageBox(editing: Boolean, waitingFiles: Int, text: String = "", photoGrid: Boolean = false) {
        Views.reset()
        val batch = ViewBatch()
            .create(1, "view", props("accessibilityId" to wire("chat-input-container")))
            .create(4, "input", props("accessibilityId" to wire("composer"), "value" to wire(text)))
            .create(SEND_NODE, "view", props("accessibilityId" to wire(if (photoGrid) "mk-send-fab" else "send"), "on" to presses))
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
    private fun sendFiles(content: String, replyTo: String? = null, channel: String = "500"): Pair<Boolean, Http?> {
        val frames = ArrayDeque<ByteArray>()
        val body = JSONObject()
            .put("content", content)
            .put("nonce", "nonce-1")
            .put("attachments", JSONArray().put(JSONObject("""{"id":"0","filename":"new.jpg","uploaded_filename":"up/new.jpg"}""")))
        if (replyTo != null) body.put("message_reference", JSONObject().put("message_id", replyTo))
        val url = "https://discord.com/api/v9/channels/$channel/messages"
        val send = Networking.Request(SEND_ID, "POST", url, listOf("Authorization" to "token"), payload = body.toString().toByteArray())
        val call = FakeDiscord.phoenixCall(Networking.Request, send)
        Phoenix.connect(enqueue = { frames += it }, call = { frame -> requests += OwnCalls.request(frame) })
        val forwarded = Host.invoke(call) != null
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
        return forwarded to answers.lastOrNull { it.id == SEND_ID }
    }

    private fun runNextTask() = tasks.removeFirst().invoke()

    private fun send(): View = Views.all(view { accessibilityId("send") }).single()

    /** The views Discord is told were pressed, from this call on. */
    private fun pressesSent(): () -> List<Int> {
        val frames = mutableListOf<ByteArray>()
        Views.connect { frames += it }
        return { frames.flatMap { ViewBatch.eventNodes(it, PRESS) } }
    }

    /** Fires [event] on [target] as Discord does, and returns what Phoenix gets, or null when nothing is left. */
    private fun fire(target: View, event: String): ByteArray? {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(target, event, WireValue.Record())
        return SameFrame.dispatch(frame)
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
            Phoenix.ungated { Host.onEvent(Http) { http -> current?.answers?.add(http) } }
        }
    }
}
