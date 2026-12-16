// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.WireValue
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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class EditAttachmentsUiTest {
    private fun prop(name: String) = FakeDiscord.VIEW_PROPS.indexOf(name)

    private fun props(vararg entries: Pair<String, WireValue>): Map<Int, WireValue> =
        entries.associate { (name, value) -> prop(name) to value }

    private fun dispatchViewEvent(target: View, event: String, value: WireValue = WireValue.Record()) {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(target, event, value)
        Views.dispatch(frame)
    }

    @BeforeTest
    fun setUp() {
        AttachmentTracker.resetForTest()
        Views.reset()
        board.set(addSwitch, true)
        board.set(replaceSwitch, true)
    }

    @AfterTest
    fun tearDown() {
        AttachmentTracker.resetForTest()
    }

    @Test
    fun `extracts message id on rowLongPress for text-only and image-only rows`() {
        AttachmentTracker.setCurrentUserForTest("u1")
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"1001","channel_id":"500","author":{"id":"u1"},"type":0,"content":"hello","attachments":[]}""")
        )
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"1002","channel_id":"500","author":{"id":"u1"},"type":0,"content":"","attachments":[{"id":"9001","filename":"pic.jpg"}]}""")
        )

        val bytes = ViewBatch()
            .create(1, "list", props("on" to WireValue.Array(listOf(wire("rowLongPress"))), "first" to wire(0)))
            .create(2, "view", props("accessibilityId" to wire("message-row")))
            .create(3, "view", props("accessibilityId" to wire("message.content:1001")))
            .create(4, "view", props("accessibilityId" to wire("message-row")))
            .create(5, "view", props("accessibilityId" to wire("att-1002-0-frame")))
            .create(6, "image", props("uri" to wire("https://media.discordapp.net/attachments/500/9001/pic.jpg")))
            .children(1, listOf(2, 4))
            .children(2, listOf(3))
            .children(4, listOf(5))
            .children(5, listOf(6))
            .bytes()
        Views.render(bytes, bytes.size)

        val listView = Views.all(view { kind("list") }).single()

        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(0)))
        val first = assertNotNull(AttachmentTracker.resolve())
        assertEquals("500", first.channelId)
        assertEquals("1001", first.messageId)
        assertNull(first.attachmentId)

        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(1)))
        val second = assertNotNull(AttachmentTracker.resolve())
        assertEquals("500", second.channelId)
        assertEquals("1002", second.messageId)
        assertNull(second.attachmentId)
    }

    @Test
    fun `clears stale target when a later long-press fails extraction and hides injected rows`() {
        AttachmentTracker.setCurrentUserForTest("u1")
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"1001","channel_id":"500","author":{"id":"u1"},"type":0,"content":"hello","attachments":[{"id":"9001","filename":"a.jpg"}]}""")
        )

        val bytes = ViewBatch()
            .create(1, "list", props("on" to WireValue.Array(listOf(wire("rowLongPress"))), "first" to wire(0)))
            .create(2, "view", props("accessibilityId" to wire("message-row")))
            .create(3, "view", props("accessibilityId" to wire("message.content:1001")))
            // Row 1 has no recognizable message/attachment IDs (e.g. system/unidentified layout).
            .create(4, "view", props("accessibilityId" to wire("message-row")))
            .create(5, "text", props("text" to wire("unknown layout")))
            .children(1, listOf(2, 4))
            .children(2, listOf(3))
            .children(4, listOf(5))
            .bytes()
        Views.render(bytes, bytes.size)

        val listView = Views.all(view { kind("list") }).single()

        // Capture message 1001 first.
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(0)))
        assertEquals("1001", AttachmentTracker.resolve()?.messageId)

        // Long-press row 1 (extraction returns null) -> must clear stale target 1001!
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(1)))
        assertNull(AttachmentTracker.resolve())

        // Long-press an out-of-range unmaterialized index after recapturing -> must also clear stale target!
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(0)))
        assertEquals("1001", AttachmentTracker.resolve()?.messageId)
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(99)))
        assertNull(AttachmentTracker.resolve())

        // With no resolved target, action sheet must not show our rows (never act on stale message A).
        Views.reset()
        val sheet = buildActionSheet(includeNativeRemove = false)
        val rendered = ViewBatch.props(Views.render(sheet, sheet.size))
        val ids = rendered.values.mapNotNull { it[prop("accessibilityId")] }
        assertFalse(wire(ADD_ATTACHMENTS_ID) in ids)
        assertFalse(wire(REPLACE_ATTACHMENT_ID) in ids)
    }

    @Test
    fun `preserves tile attachmentId when longPress and rowLongPress fire in either order for one gesture`() {
        var fakeClock = 1_000_000_000L
        AttachmentTracker.clockNanos = { fakeClock }
        AttachmentTracker.recordMessageJson(
            JSONObject(
                """{"id":"2001","channel_id":"600","author":{"id":"u1"},"type":0,"content":"caption","attachments":[
                    {"id":"7000000000000001","filename":"a.jpg"},
                    {"id":"7000000000000002","filename":"b.jpg"}
                ]}"""
            )
        )

        val bytes = ViewBatch()
            .create(1, "list", props("on" to WireValue.Array(listOf(wire("rowLongPress"))), "first" to wire(0)))
            .create(2, "view", props("accessibilityId" to wire("message-row")))
            .create(3, "view", props("accessibilityId" to wire("att-2001-0-frame"), "on" to WireValue.Array(listOf(wire("longPress")))))
            .create(4, "image", props("uri" to wire("https://cdn.discordapp.com/attachments/600/7000000000000001/a.jpg")))
            .create(5, "view", props("accessibilityId" to wire("att-2001-1-frame"), "on" to WireValue.Array(listOf(wire("longPress")))))
            .create(6, "image", props("uri" to wire("https://cdn.discordapp.com/attachments/600/7000000000000002/b.jpg")))
            .children(1, listOf(2))
            .children(2, listOf(3, 5))
            .children(3, listOf(4))
            .children(5, listOf(6))
            .bytes()
        Views.render(bytes, bytes.size)

        val listView = Views.all(view { kind("list") }).single()
        val tile2 = Views.all(view { accessibilityId("att-2001-1-frame") }).single()

        // Order 1: tile longPress first, then rowLongPress 5ms later -> must keep tile 2's attachmentId.
        dispatchViewEvent(tile2, "longPress")
        fakeClock += 5_000_000L
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(0)))
        val afterTileThenRow = assertNotNull(AttachmentTracker.resolve())
        assertEquals("2001", afterTileThenRow.messageId)
        assertEquals("7000000000000002", afterTileThenRow.attachmentId)

        // Order 2: rowLongPress first, then tile longPress 5ms later -> must resolve tile 2's attachmentId.
        fakeClock += 1_000_000_000L
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(0)))
        assertNull(AttachmentTracker.resolve()?.attachmentId)
        fakeClock += 5_000_000L
        dispatchViewEvent(tile2, "longPress")
        val afterRowThenTile = assertNotNull(AttachmentTracker.resolve())
        assertEquals("2001", afterRowThenTile.messageId)
        assertEquals("7000000000000002", afterRowThenTile.attachmentId)

        // A later separate rowLongPress (>500ms later) clears the old attachmentId.
        fakeClock += 1_000_000_000L
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(0)))
        val laterRowPress = assertNotNull(AttachmentTracker.resolve())
        assertEquals("2001", laterRowPress.messageId)
        assertNull(laterRowPress.attachmentId)
    }

    @Test
    fun `ignores foreign CDN URLs in reply previews and prefers cached channelId`() {
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"2500","channel_id":"500","author":{"id":"u1"},"type":19,"content":"replying","attachments":[]}""")
        )

        val bytes = ViewBatch()
            .create(1, "list", props("on" to WireValue.Array(listOf(wire("rowLongPress"))), "first" to wire(0)))
            .create(2, "view", props("accessibilityId" to wire("message-row")))
            // Reply preview thumbnail from another channel (999) appears BEFORE message.content:2500!
            .create(3, "image", props("uri" to wire("https://cdn.discordapp.com/attachments/999/888888/reply_thumb.jpg")))
            .create(4, "view", props("accessibilityId" to wire("message.content:2500")))
            .children(1, listOf(2))
            .children(2, listOf(3, 4))
            .bytes()
        Views.render(bytes, bytes.size)

        val listView = Views.all(view { kind("list") }).single()
        dispatchViewEvent(listView, "rowLongPress", record("index" to wire(0)))

        // Raw target must NOT have scraped foreign channel 999, and resolved target uses cached channel 500.
        assertNull(AttachmentTracker.lastTarget?.channelId)
        val resolved = assertNotNull(AttachmentTracker.resolve())
        assertEquals("500", resolved.channelId)
        assertEquals("2500", resolved.messageId)

        // Even if a target explicitly carries a stale channelId, cached.channelId wins.
        AttachmentTracker.setTargetForTest(LongPressTarget(channelId = "999", messageId = "2500"))
        assertEquals("500", AttachmentTracker.resolve()?.channelId)
    }

    @Test
    fun `does not guess attachment by mosaic index when message has mixed non-media and media files`() {
        AttachmentTracker.recordMessageJson(
            JSONObject(
                """{"id":"2600","channel_id":"600","author":{"id":"u1"},"type":0,"content":"","attachments":[
                    {"id":"8000000000000001","filename":"a.pdf","content_type":"application/pdf"},
                    {"id":"8000000000000002","filename":"b.png","content_type":"image/png"}
                ]}"""
            )
        )

        val bytes = ViewBatch()
            .create(1, "view", props("accessibilityId" to wire("message-row")))
            // Tile index 0 with no CDN URI (e.g. failed thumb): must NOT map to attachments[0] (a.pdf)!
            .create(2, "view", props("accessibilityId" to wire("att-2600-0-frame"), "on" to WireValue.Array(listOf(wire("longPress")))))
            .children(1, listOf(2))
            .bytes()
        Views.render(bytes, bytes.size)

        val tile = Views.all(view { accessibilityId("att-2600-0-frame") }).single()
        dispatchViewEvent(tile, "longPress")
        val resolved = assertNotNull(AttachmentTracker.resolve())
        assertEquals("2600", resolved.messageId)
        assertNull(resolved.attachmentId)
        assertNull(resolveAttachmentId(resolved))
    }

    @Test
    fun `merges partial MESSAGE_UPDATE without wiping existing author or attachments`() {
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"3001","channel_id":"700","author":{"id":"u1"},"type":0,"content":"hello","attachments":[{"id":"8001","filename":"a.png"}]}""")
        )
        FakeDiscord.received(
            "MESSAGE_UPDATE",
            """{"id":"3001","channel_id":"700","edited_timestamp":"2026-12-16T15:01:00Z","embeds":[{"type":"link"}]}"""
        )
        val merged = assertNotNull(AttachmentTracker.message("3001"))
        assertEquals("u1", merged.authorId)
        assertEquals(listOf("8001"), merged.attachments?.map { it.id })
        assertEquals("2026-12-16T15:01:00Z", merged.editedTimestamp)
    }

    @Test
    fun `adds Replace and Add Attachments in exact order with one separator each across anchor positions`() {
        AttachmentTracker.setCurrentUserForTest("u1")
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"4001","channel_id":"800","author":{"id":"u1"},"type":0,"content":"","attachments":[{"id":"9901","filename":"only.jpg"}]}""")
        )
        AttachmentTracker.setTargetForTest(LongPressTarget("800", "4001", "9901"))

        fun labelsFor(containerId: Int, renderedBytes: ByteArray): List<String> {
            val allProps = ViewBatch.props(renderedBytes)
            val allChildren = ViewBatch.children(renderedBytes)
            val childIds = assertNotNull(allChildren[containerId])
            return childIds.map { childId ->
                val p = allProps[childId].orEmpty()
                val role = (p[prop("role")] as? WireValue.Bytes)?.text
                val a11y = (p[prop("accessibilityId")] as? WireValue.Bytes)?.text
                when {
                    role == null -> "SEP"
                    a11y != null -> a11y
                    else -> "ROW:$childId"
                }
            }
        }

        // Case 1: Modify Attachment FIRST, Edit Message in the MIDDLE, NO native Remove Attachment.
        val firstBatch = buildActionSheet(includeNativeRemove = false, modifyPosition = Position.FIRST, editPosition = Position.MIDDLE)
        val rendered1 = Views.render(firstBatch, firstBatch.size)
        assertEquals(
            listOf("ROW:11", "SEP", "ROW:15", "SEP", REPLACE_ATTACHMENT_ID),
            labelsFor(10, rendered1)
        )
        assertEquals(
            listOf("message.actions.reply", "SEP", "message.actions.edit", "SEP", "message.actions.delete", "SEP", ADD_ATTACHMENTS_ID),
            labelsFor(20, rendered1)
        )

        // Case 2: Modify Attachment in the MIDDLE (separators on BOTH sides!), NO native Remove Attachment.
        Views.reset()
        val middleBatch = buildActionSheet(includeNativeRemove = false, modifyPosition = Position.MIDDLE, editPosition = Position.FIRST)
        val rendered2 = Views.render(middleBatch, middleBatch.size)
        assertEquals(
            listOf("ROW:15", "SEP", "ROW:11", "SEP", "ROW:40", "SEP", REPLACE_ATTACHMENT_ID),
            labelsFor(10, rendered2)
        )

        // Case 3: Modify Attachment LAST, WITH native Remove Attachment.
        Views.reset()
        val lastWithNative = buildActionSheet(includeNativeRemove = true, modifyPosition = Position.LAST, editPosition = Position.LAST)
        val rendered3 = Views.render(lastWithNative, lastWithNative.size)
        assertEquals(
            listOf("ROW:15", "SEP", "ROW:19", "SEP", "ROW:11", "SEP", REPLACE_ATTACHMENT_ID),
            labelsFor(10, rendered3)
        )
        assertEquals(
            listOf("message.actions.delete", "SEP", "message.actions.edit", "SEP", ADD_ATTACHMENTS_ID),
            labelsFor(20, rendered3)
        )
    }

    @Test
    fun `hides Add Attachments when message already has 10 attachments or is a forwarded message`() {
        AttachmentTracker.setCurrentUserForTest("u1")
        val tenAttachments = (1..10).joinToString(",") { """{"id":"$it","filename":"f$it.jpg"}""" }
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"5001","channel_id":"800","author":{"id":"u1"},"type":0,"content":"full","attachments":[$tenAttachments]}""")
        )
        AttachmentTracker.setTargetForTest(LongPressTarget("800", "5001", "1"))

        val sheet = buildActionSheet(includeNativeRemove = true)
        val rendered = ViewBatch.props(Views.render(sheet, sheet.size))
        val ids = rendered.values.mapNotNull { it[prop("accessibilityId")] }
        assertFalse(wire(ADD_ATTACHMENTS_ID) in ids, "Add Attachments should be hidden when message already has 10 files")
        assertTrue(wire(REPLACE_ATTACHMENT_ID) in ids, "Replace Attachment should still be available at 10 files")

        // Forwarded message: hide both.
        Views.reset()
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"5002","channel_id":"800","author":{"id":"u1"},"type":0,"content":"","attachments":[],"message_snapshots":[{"message":{}}]}""")
        )
        AttachmentTracker.setTargetForTest(LongPressTarget("800", "5002", "1"))
        val renderedForward = ViewBatch.props(Views.render(sheet, sheet.size))
        val forwardIds = renderedForward.values.mapNotNull { it[prop("accessibilityId")] }
        assertFalse(wire(ADD_ATTACHMENTS_ID) in forwardIds)
        assertFalse(wire(REPLACE_ATTACHMENT_ID) in forwardIds)
    }

    @Test
    fun `offers Replace only when the long-pressed attachment can be identified`() {
        AttachmentTracker.setCurrentUserForTest("u1")
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"6001","channel_id":"800","author":{"id":"u1"},"type":0,"content":"","attachments":[
                {"id":"9101","filename":"a.pdf"},{"id":"9102","filename":"b.png"}]}""")
        )
        val sheet = buildActionSheet(includeNativeRemove = true)
        fun replaceShown(): Boolean {
            Views.reset()
            val rendered = ViewBatch.props(Views.render(sheet, sheet.size))
            return wire(REPLACE_ATTACHMENT_ID) in rendered.values.mapNotNull { it[prop("accessibilityId")] }
        }

        AttachmentTracker.setTargetForTest(LongPressTarget("800", "6001", null))
        assertFalse(replaceShown(), "Replace must not be offered when no tile id names one of two attachments")

        AttachmentTracker.setTargetForTest(LongPressTarget("800", "6001", "9102"))
        assertTrue(replaceShown())
    }

    @Test
    fun `targets the only visible attachment of a post that also has a thumbnail`() {
        AttachmentTracker.setCurrentUserForTest("u1")
        AttachmentTracker.recordMessageJson(
            JSONObject("""{"id":"6002","channel_id":"800","author":{"id":"u1"},"type":0,"content":"","attachments":[
                {"id":"9201","filename":"clip.mp4","content_type":"video/mp4"},
                {"id":"9202","filename":"thumb.jpg","content_type":"image/jpeg","flags":2}]}""")
        )
        AttachmentTracker.setTargetForTest(LongPressTarget("800", "6002", null))

        assertEquals("9201", resolveAttachmentId(AttachmentTracker.resolve()))
    }

    private enum class Position { FIRST, MIDDLE, LAST }

    private fun buildActionSheet(
        includeNativeRemove: Boolean,
        modifyPosition: Position = Position.FIRST,
        editPosition: Position = Position.FIRST
    ): ByteArray {
        val batch = ViewBatch()
            .create(1, "sheet", props("on" to WireValue.Array(listOf(wire("dismiss")))))
            .create(2, "view", props("accessibilityId" to wire("message.actions.root")))
            // Attachment action group (node 10)
            .create(10, "stack", emptyMap())
            .create(11, "view", props("role" to wire("button"), "on" to WireValue.Array(listOf(wire("press")))))
            .create(12, "image", props("uri" to wire("res://ic_mana_pencil")))
            .create(13, "text", props("text" to wire("Anhang bearbeiten")))
            .create(14, "view", emptyMap()) // sep
            .create(15, "view", props("role" to wire("button"), "on" to WireValue.Array(listOf(wire("press")))))
            .create(16, "image", props("uri" to wire("res://ic_mana_download")))
            .create(17, "text", props("text" to wire("Speichern")))
            .create(40, "view", props("role" to wire("button"), "on" to WireValue.Array(listOf(wire("press")))))
            .create(41, "image", props("uri" to wire("res://ic_mana_link")))
            .create(42, "text", props("text" to wire("Link kopieren")))
            .create(43, "view", emptyMap()) // sep 2
            // Message action group (node 20)
            .create(20, "stack", emptyMap())
            .create(21, "view", props("accessibilityId" to wire("message.actions.edit"), "role" to wire("button"), "on" to WireValue.Array(listOf(wire("press")))))
            .create(22, "image", props("uri" to wire("res://ic_mana_pencil")))
            .create(23, "text", props("text" to wire("Nachricht bearbeiten")))
            .create(24, "view", emptyMap()) // sep
            .create(25, "view", props("accessibilityId" to wire("message.actions.delete"), "role" to wire("button")))
            .create(26, "image", props("uri" to wire("res://ic_mana_trash")))
            .create(27, "text", props("text" to wire("Löschen"), "color" to wire(0xFFDA373CL)))
            .create(28, "view", props("accessibilityId" to wire("message.actions.reply"), "role" to wire("button")))
            .create(29, "view", emptyMap()) // sep 2

        if (includeNativeRemove) {
            batch
                .create(18, "view", emptyMap())
                .create(19, "view", props("role" to wire("button"), "on" to WireValue.Array(listOf(wire("press")))))
                .create(30, "image", props("uri" to wire("res://ic_mana_trash")))
                .create(31, "text", props("text" to wire("Anhang entfernen")))
                .children(19, listOf(30, 31))
        }

        val attChildren = when {
            includeNativeRemove && modifyPosition == Position.LAST -> listOf(15, 14, 19, 18, 11)
            includeNativeRemove -> listOf(11, 14, 15, 18, 19)
            modifyPosition == Position.FIRST -> listOf(11, 14, 15)
            modifyPosition == Position.MIDDLE -> listOf(15, 14, 11, 43, 40)
            else -> listOf(15, 14, 11)
        }

        val msgChildren = when (editPosition) {
            Position.FIRST -> listOf(21, 24, 25)
            Position.MIDDLE -> listOf(28, 29, 21, 24, 25)
            Position.LAST -> listOf(25, 24, 21)
        }

        return batch
            .children(1, listOf(2))
            .children(2, listOf(10, 20))
            .children(10, attChildren)
            .children(11, listOf(12, 13))
            .children(15, listOf(16, 17))
            .children(40, listOf(41, 42))
            .children(20, msgChildren)
            .children(21, listOf(22, 23))
            .children(25, listOf(26, 27))
            .bytes()
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var addSwitch: Switch
        private lateinit var replaceSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            addSwitch = board.add("addAttachments", "Media", "Add attachments", "", default = true, Applies.AT_ONCE)
                .also(::addAttachments)
            replaceSwitch = board.add("replaceAttachment", "Media", "Replace attachment", "", default = true, Applies.AT_ONCE)
                .also(::replaceAttachment)
        }
    }
}
