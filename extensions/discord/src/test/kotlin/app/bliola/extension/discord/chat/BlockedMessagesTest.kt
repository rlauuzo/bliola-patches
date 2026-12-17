// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.BeforeClass

class BlockedMessagesTest {
    private fun props(vararg entries: Pair<String, WireValue>): Map<Int, WireValue> =
        entries.associate { (name, value) -> FakeDiscord.VIEW_PROPS.indexOf(name) to value }

    private fun dispatch(type: String, data: String) =
        FakeDiscord.deliver(FakeDiscord.gatewayFrame("""{"t":"$type","s":1,"op":0,"d":$data}"""))

    /** Starts a session in which user 2 is blocked, 3 is an ignored friend and 4 is a friend. */
    private fun ready() {
        dispatch("READY", """{"relationships":[{"id":"2","type":2,"user_ignored":false},{"id":"3","type":1,"user_ignored":true},{"id":"4","type":1,"user_ignored":false}]}""")
    }

    private fun shown(author: String) = dispatch("MESSAGE_CREATE", """{"id":"1","channel_id":"9","author":{"id":"$author"},"content":"hi"}""") != null

    /**
     * Renders a message list holding a message with one pressable label, such as a bot's lone button, and a
     * collapsed row of blocked messages, and returns which of the two were pressed. Each list gets views of its own,
     * as each chat Discord opens does.
     */
    private fun pressedInChat(): List<String> {
        val list = nextNode
        nextNode += 8
        val (message, buttonRow, button, buttonLabel) = listOf(list + 1, list + 2, list + 3, list + 4)
        val (cell, collapsed, collapsedLabel) = listOf(list + 5, list + 6, list + 7)
        val pressed = mutableListOf<ByteArray>()
        Views.reset()
        Views.connect { pressed += it }
        val batch = ViewBatch()
            .create(list, "list", emptyMap())
            .create(message, "view", props("accessibilityId" to wire("message-row")))
            .create(buttonRow, "view", emptyMap())
            .create(button, "view", props("on" to presses))
            .create(buttonLabel, "text", emptyMap())
            .create(cell, "view", emptyMap())
            .create(collapsed, "view", props("on" to presses))
            .create(collapsedLabel, "text", emptyMap())
            .children(list, listOf(message, cell))
            .children(message, listOf(buttonRow))
            .children(buttonRow, listOf(button))
            .children(button, listOf(buttonLabel))
            .children(cell, listOf(collapsed))
            .children(collapsed, listOf(collapsedLabel))
            .bytes()
        Views.render(batch, batch.size)
        val names = mapOf(button to "button", collapsed to "collapsed")
        return pressed.flatMap { ViewBatch.eventNodes(it, PRESS) }.map { names[it] ?: "view $it" }
    }

    private fun withSwitches(vararg on: Switch, test: () -> Unit) {
        on.forEach { board.set(it, true) }
        try {
            test()
        } finally {
            on.forEach { board.set(it, false) }
        }
    }

    @Test
    fun `hides messages from blocked and ignored users`() = withSwitches(hide) {
        ready()
        assertFalse(shown("2"))
        assertFalse(shown("3"))
        assertTrue(shown("4"))
    }

    @Test
    fun `follows blocks made and removed during the session`() = withSwitches(hide) {
        ready()
        dispatch("RELATIONSHIP_ADD", """{"id":"4","type":2,"user_ignored":false,"user":{"id":"4"}}""")
        dispatch("RELATIONSHIP_REMOVE", """{"id":"2","type":2}""")
        assertFalse(shown("4"))
        assertTrue(shown("2"))
    }

    @Test
    fun `keeps a block through an update that leaves out its type`() = withSwitches(hide) {
        ready()
        dispatch("RELATIONSHIP_UPDATE", """{"id":"2","nickname":"x"}""")
        assertFalse(shown("2"))
    }

    @Test
    fun `keeps the known blocks through a session that does not list relationships`() = withSwitches(hide) {
        ready()
        dispatch("READY", """{"relationships":null}""")
        assertFalse(shown("2"))
    }

    @Test
    fun `opens a collapsed row and never a label inside a message`() = withSwitches(show) {
        ready()
        assertEquals(listOf("collapsed"), pressedInChat())
    }

    @Test
    fun `opens nothing while hidden blocked messages leave no row to open`() = withSwitches(show, hide) {
        ready()
        assertEquals(emptyList(), pressedInChat())
    }

    @Test
    fun `opens nothing for an account that blocked nobody`() = withSwitches(show) {
        dispatch("READY", """{"relationships":[{"id":"4","type":1,"user_ignored":false}]}""")
        assertEquals(emptyList(), pressedInChat())
    }

    @Test
    fun `leaves messages alone while both switches are off`() {
        ready()
        assertTrue(shown("2"))
        assertEquals(emptyList(), pressedInChat())
    }

    companion object {
        private val presses = WireValue.Array(listOf(wire("press")))
        private val PRESS = FakeDiscord.VIEW_PROPS.indexOf("press")
        private var nextNode = 200
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var hide: Switch
        private lateinit var show: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            hide = board.add("hideBlockedMessages", "Chat", "Hide blocked messages", "", default = false, Applies.AT_ONCE)
                .also(::hideBlockedMessages)
            show = board.add("showBlockedMessages", "Chat", "Show blocked messages", "", default = false, Applies.AT_ONCE)
                .also(::showBlockedMessages)
        }
    }
}
