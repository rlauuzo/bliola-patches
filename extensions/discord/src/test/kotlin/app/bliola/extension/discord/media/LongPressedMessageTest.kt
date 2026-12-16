// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.record
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class LongPressedMessageTest {
    @BeforeTest
    fun setUp() {
        LongPressedMessage.resetForTest()
        Views.reset()
    }

    @Test
    fun `names the message from its row header, not from the image of the message it replies to`() {
        record(id = "1999", attachmentId = "9999")
        val list = chat()

        rowLongPress(list, index = 0)

        assertEquals("2001", LongPressedMessage.id())
    }

    @Test
    fun `names a row that shows only a file through the file`() {
        record(id = "2002", attachmentId = "9002")
        val list = chat()

        rowLongPress(list, index = 1)

        assertEquals("2002", LongPressedMessage.id())
    }

    @Test
    fun `names nothing for a file it has not seen in a message`() {
        val list = chat()

        rowLongPress(list, index = 1)

        assertNull(LongPressedMessage.id())
    }

    @Test
    fun `names the message of a long-pressed image`() {
        record(id = "2002", attachmentId = "9002")
        chat()

        fire(node("2001-image"), "longPress")
        assertEquals("2001", LongPressedMessage.id())

        fire(node("2002-image"), "longPress")
        assertEquals("2002", LongPressedMessage.id())
    }

    @Test
    fun `forgets the message when a later long-press names none`() {
        val list = chat()

        rowLongPress(list, index = 0)
        assertEquals("2001", LongPressedMessage.id())

        fire(node("2002-image"), "longPress")
        assertNull(LongPressedMessage.id())
    }

    @Test
    fun `names a message from its attachment view`() {
        val bytes = ViewBatch()
            .create(1, "list", props("on" to WireValue.Array(listOf(wire("rowLongPress"))), "first" to wire(0)))
            .create(2, "view", props("accessibilityId" to wire("message-row")))
            .create(3, "view", props("accessibilityId" to wire("att-2003-0-frame")))
            .children(1, listOf(2))
            .children(2, listOf(3))
            .bytes()
        Views.render(bytes, bytes.size)

        rowLongPress(Views.all(view { kind("list") }).single(), index = 0)

        assertEquals("2003", LongPressedMessage.id())
    }

    @Test
    fun `names a message sent in this session through its picked file`() {
        send("picked://p7", nonce = "n1", messageId = "3001")

        rowLongPress(freshRow("picked://p7"), index = 0)

        assertEquals("3001", LongPressedMessage.id())
    }

    @Test
    fun `names a message sent while the photo grid is open through its picked file`() {
        send("picked://p8", nonce = "n1", messageId = "3003", button = "mk-send-fab")

        rowLongPress(freshRow("picked://p8"), index = 0)

        assertEquals("3003", LongPressedMessage.id())
    }

    @Test
    fun `names nothing for a picked file that went out in two messages`() {
        send("picked://p7", nonce = "n1", messageId = "3001")
        send("picked://p7", nonce = "n2", messageId = "3002")

        rowLongPress(freshRow("picked://p7"), index = 0)

        assertNull(LongPressedMessage.id())
    }

    @Test
    fun `leaves the staged files to their own send when a sticker goes out first`() {
        pressSend("picked://p9")
        sendAnswered(nonce = "s1", messageId = "3009", withFiles = false)
        sendAnswered(nonce = "n9", messageId = "3010", withFiles = true)

        rowLongPress(freshRow("picked://p9"), index = 0)

        assertEquals("3010", LongPressedMessage.id())
    }

    @Test
    fun `names a fresh message by a picked file only it was sent with`() {
        send("picked://p7", nonce = "n1", messageId = "3001")
        send("picked://p7", nonce = "n2", messageId = "3002")
        send("picked://p7", "picked://p8", nonce = "n3", messageId = "3003")

        rowLongPress(freshRow("picked://p7", "picked://p8"), index = 0)

        assertEquals("3003", LongPressedMessage.id())
    }

    @Test
    fun `passes a send through when its body is not JSON`() {
        val sent = FakeDiscord.request("POST", "https://discord.com/api/v9/channels/500/messages", "--boundary\r\ncontent")

        assertTrue(sent.forwarded)
    }

    /** The user taps [button] with [picks] staged, and Discord's server answers that send with message [messageId]. */
    private fun send(vararg picks: String, nonce: String, messageId: String, button: String = "send") {
        pressSend(*picks, button = button)
        sendAnswered(nonce, messageId, withFiles = true)
    }

    private fun pressSend(vararg picks: String, button: String = "send") {
        Views.reset()
        val files = picks.indices.map { 10 + it }
        val box = ViewBatch().create(1, "view", props("accessibilityId" to wire("chat-input-container")))
        picks.forEachIndexed { i, pick -> box.create(files[i], "image", props("uri" to wire(pick))) }
        val bytes = box
            .create(3, "view", props("accessibilityId" to wire(button), "on" to WireValue.Array(listOf(wire("press")))))
            .children(1, files + 3)
            .bytes()
        Views.render(bytes, bytes.size)
        fire(Views.all(view { accessibilityId(button) }).single(), "press")
    }

    /** Discord sends a message, with uploaded files or none (a sticker), and its server answers with [messageId]. */
    private fun sendAnswered(nonce: String, messageId: String, withFiles: Boolean) {
        val files = if (withFiles) ""","attachments":[{"id":"0","filename":"a.jpg","uploaded_filename":"up/a.jpg"}]""" else ""
        FakeDiscord.response(
            "https://discord.com/api/v9/channels/500/messages",
            """{"id":"$messageId","nonce":"$nonce","attachments":[${if (withFiles) """{"id":"9$messageId"}""" else ""}]}""",
            method = "POST",
            payload = """{"content":"","nonce":"$nonce"$files}"""
        )
    }

    /** A follow-on row of a message sent in this session, which shows its files from their picked copies. */
    private fun freshRow(vararg picks: String): View {
        Views.reset()
        val images = picks.indices.map { 3 + it }
        val batch = ViewBatch()
            .create(1, "list", props("on" to WireValue.Array(listOf(wire("rowLongPress"))), "first" to wire(0)))
            .create(2, "view", props("accessibilityId" to wire("message-row")))
        picks.forEachIndexed { i, pick -> batch.create(images[i], "image", props("uri" to wire(pick))) }
        val bytes = batch
            .children(1, listOf(2))
            .children(2, images)
            .bytes()
        Views.render(bytes, bytes.size)
        return Views.all(view { kind("list") }).single()
    }

    private fun record(id: String, attachmentId: String) =
        LongPressedMessage.record(JSONObject("""{"id":"$id","attachments":[{"id":"$attachmentId"}]}"""))

    /**
     * Two rows as Discord draws them on a phone: a reply whose header names message 2001 above a preview of
     * message 1999's image, followed by its own image, then a follow-on row of message 2002 that shows only an image.
     */
    private fun chat(): View {
        val longPress = WireValue.Array(listOf(wire("longPress")))
        val bytes = ViewBatch()
            .create(1, "list", props("on" to WireValue.Array(listOf(wire("rowLongPress"))), "first" to wire(0)))
            .create(2, "view", props("accessibilityId" to wire("message-row")))
            .create(3, "image", props("uri" to wire(link("9999"))))
            .create(4, "view", props("accessibilityId" to wire("message.author:2001")))
            .create(5, "view", props("accessibilityId" to wire("message.timestamp:2001")))
            .create(6, "stack", props("accessibilityId" to wire("2001-image"), "on" to longPress))
            .create(7, "image", props("uri" to wire(link("9001"))))
            .create(8, "view", props("accessibilityId" to wire("message-row")))
            .create(9, "stack", props("accessibilityId" to wire("2002-image"), "on" to longPress))
            .create(10, "image", props("uri" to wire(link("9002"))))
            .children(1, listOf(2, 8))
            .children(2, listOf(3, 4, 5, 6))
            .children(6, listOf(7))
            .children(8, listOf(9))
            .children(9, listOf(10))
            .bytes()
        Views.render(bytes, bytes.size)
        return Views.all(view { kind("list") }).single()
    }

    private fun link(attachmentId: String) = "https://media.discordapp.net/attachments/500/$attachmentId/photo.jpg?ex=1"

    private fun node(id: String) = Views.all(view { accessibilityId(id) }).single()

    private fun rowLongPress(list: View, index: Int) = fire(list, "rowLongPress", record("index" to wire(index)))

    private fun fire(target: View, event: String, value: WireValue = WireValue.Record()) {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(target, event, value)
        Views.dispatch(frame)
    }

    private fun props(vararg entries: Pair<String, WireValue>): Map<Int, WireValue> =
        entries.associate { (name, value) -> FakeDiscord.VIEW_PROPS.indexOf(name) to value }

    companion object {
        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            LongPressedMessage.ensureInstalled()
        }
    }
}
