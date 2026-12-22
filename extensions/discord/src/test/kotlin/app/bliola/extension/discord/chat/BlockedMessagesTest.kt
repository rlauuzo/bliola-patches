// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.phoenix.forgetViews
import app.bliola.extension.discord.phoenix.node
import app.bliola.extension.discord.phoenix.render
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.BeforeClass

class BlockedMessagesTest {
    private fun dispatch(type: String, data: String) =
        FakeDiscord.deliver(FakeDiscord.gatewayFrame("""{"t":"$type","s":1,"op":0,"d":$data}"""))

    /** Starts a session in which user 2 is blocked, 3 is an ignored friend and 4 is a friend. */
    private fun ready() {
        dispatch("READY", """{"relationships":[{"id":"2","type":2,"user_ignored":false},{"id":"3","type":1,"user_ignored":true},{"id":"4","type":1,"user_ignored":false}]}""")
    }

    private fun shown(author: String) = dispatch("MESSAGE_CREATE", """{"id":"1","channel_id":"9","author":{"id":"$author"},"content":"hi"}""") != null

    /**
     * Renders the chat of [channel], whose message has one pressable label, such as a bot's lone button, over runs of
     * blocked messages that are open or not. Phoenix numbers the list of every chat the same. The returned function
     * tells which views were pressed so far.
     */
    private fun openChat(channel: Int = 9, vararg runs: Boolean = booleanArrayOf(false)): () -> List<String> {
        val pressed = mutableListOf<ByteArray>()
        Views.connect { pressed += it }
        fun label(role: String, vararg props: Pair<String, WireValue>) =
            node("view", "role" to wire(role), "on" to presses, *props, children = listOf(node("text")))
        val message = node(
            "view", "accessibilityId" to wire("message-row"),
            children = listOf(node("view", "accessibilityId" to wire("message.content:$channel")), node("view", children = listOf(label("button"))))
        )
        val cells = runs.mapIndexed { index, open ->
            val background = if (open) arrayOf("background" to wire(0xFF112233L)) else emptyArray()
            node("view", children = listOf(label("run $index", *background)))
        }
        render(node("list", children = listOf(message) + cells))
        val roles = Views.all(view { on("press") }).associate { it.id to (it.prop("role") as WireValue.Bytes).text }
        return { pressed.flatMap { ViewBatch.eventNodes(it, "press") }.map { roles[it] ?: "view $it" } }
    }

    private fun pressedInChat() = openChat()()

    /** Phoenix gets message [channel] of [channel], so the chat that shows it is known. */
    private fun load(channel: Int) = dispatch("MESSAGE_CREATE", """{"id":"$channel","channel_id":"$channel","author":{"id":"4"},"content":"hi"}""")

    /** Renders a batch that changes no view, as Discord does after [Views.refresh]. */
    private fun renderNothing() {
        val batch = ViewBatch().bytes()
        Views.render(batch, batch.size)
    }

    private fun withSwitches(vararg on: Switch, test: () -> Unit) {
        on.forEach { board.set(it, true) }
        try {
            test()
        } finally {
            on.forEach { board.set(it, false) }
        }
    }

    @BeforeTest
    fun forget() = forgetViews()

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
    fun `follows an ignore changed by an update that leaves out its type`() = withSwitches(hide) {
        ready()
        dispatch("RELATIONSHIP_UPDATE", """{"id":"4","user_ignored":true}""")
        dispatch("RELATIONSHIP_UPDATE", """{"id":"3","user_ignored":false}""")
        assertFalse(shown("4"))
        assertTrue(shown("3"))
    }

    @Test
    fun `keeps a block and an ignore through updates that leave out their field`() = withSwitches(hide) {
        ready()
        dispatch("RELATIONSHIP_UPDATE", """{"id":"2","nickname":"x"}""")
        dispatch("RELATIONSHIP_UPDATE", """{"id":"2","user_ignored":false}""")
        dispatch("RELATIONSHIP_UPDATE", """{"id":"3","type":1,"nickname":"x"}""")
        assertFalse(shown("2"))
        assertFalse(shown("3"))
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
        assertEquals(listOf("run 0"), pressedInChat())
    }

    @Test
    fun `opens a collapsed row again in a new guest that numbers its views the same`() = withSwitches(show) {
        ready()
        assertEquals(listOf("run 0"), pressedInChat())
        forgetViews()
        assertEquals(listOf("run 0"), pressedInChat())
    }

    @Test
    fun `opens a row drawn before the session listed any block`() = withSwitches(show) {
        dispatch("READY", """{"relationships":[]}""")
        val pressed = openChat()
        ready()
        renderNothing()
        assertEquals(listOf("run 0"), pressed())
    }

    @Test
    fun `opens a collapsed row once however often Discord draws it`() = withSwitches(show) {
        ready()
        val pressed = openChat()
        Views.refresh()
        renderNothing()
        assertEquals(listOf("run 0"), pressed())
    }

    // Discord keeps one run open, and a row drawn again has a new view.
    @Test
    fun `presses no other run of a chat, as that would close the first`() = withSwitches(show) {
        ready()
        load(9)
        assertEquals(listOf("run 0"), openChat(9, false, false)())
        assertEquals(emptyList(), openChat(9, false, true)())
        assertEquals(emptyList(), openChat(9, false)())
    }

    @Test
    fun `leaves a run the user opened alone`() = withSwitches(show) {
        ready()
        assertEquals(emptyList(), openChat(9, false, true)())
    }

    @Test
    fun `opens a run in the next chat, which Discord draws in the same list`() = withSwitches(show) {
        ready()
        load(9)
        openChat(9)
        load(10)
        assertEquals(listOf("run 0"), openChat(10)())
    }

    // Discord draws a chat from its cache before the messages load.
    @Test
    fun `opens a run in the next chat once its messages load`() = withSwitches(show) {
        ready()
        load(9)
        openChat(9)
        val pressed = openChat(11)
        assertEquals(emptyList(), pressed())
        load(11)
        renderNothing()
        assertEquals(listOf("run 0"), pressed())
    }

    @Test
    fun `opens collapsed rows while Hide blocked messages waits for a restart`() = withSwitches(show) {
        val pending = board.add("hideBlockedMessages", "Chat", "Hide blocked messages", "", default = false, Applies.AFTER_RESTART)
        // Show yields to the Hide switch registered last.
        hideBlockedMessages(pending)
        try {
            board.set(pending, true)
            ready()
            assertEquals(listOf("run 0"), pressedInChat())
        } finally {
            hideBlockedMessages(hide)
        }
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
