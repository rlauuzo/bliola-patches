// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.servers

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.Node
import app.bliola.extension.discord.phoenix.OwnCalls
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.phoenix.node
import app.bliola.extension.discord.phoenix.render
import app.bliola.extension.discord.privacy.localReadState
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.record
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.BeforeClass

class MarkAllServersReadTest {
    private val frames = CopyOnWriteArrayList<ByteArray>()

    private val button = "role" to wire("button")

    private fun menuRow(id: String, icon: String, vararg props: Pair<String, WireValue>) = node(
        "view", "accessibilityId" to wire("menu-row-$id"), button, *props,
        children = listOf(node("image", "uri" to wire("res://$icon")), node("text", "text" to wire(id)))
    )

    private val moreOptions = menuRow("more-options", "ic_mana_settings")

    /** Renders a rail of [servers] whose last holds its open menu of [menu] rows. */
    private fun rail(servers: Int, vararg menu: Node) = render(
        node("list", children = (1..servers).map { server ->
            val marks = "accessibilityActions" to WireValue.Array(listOf(record("name" to wire("mark-as-read"))))
            val opened = if (server == servers) listOf(node("popover", "radius" to wire(12.0), children = menu.toList())) else emptyList()
            node("view", "accessibilityId" to wire("navigation.server:$server"), marks, children = opened)
        })
    )

    private fun menuRows(): List<View> = Views.all(view { kind("popover") }).single().children

    private fun markAll() = menuRows().single { it.accessibilityId == "bliola.mark-all-servers-read" }

    private fun events(name: String) = frames.flatMap { ViewBatch.eventNodes(it, name) }

    // A pass may send Discord a Mark As Read meanwhile, so the press is found among the frames by its event.
    private fun press(target: View) {
        Views.send(target, "press", WireValue.Record())
        Views.dispatch(frames.last { ViewBatch.eventNodes(it, "press").isNotEmpty() })
    }

    private fun marked() = events("accessibilityAction").size

    private fun awaitMarked(count: Int) {
        val until = System.nanoTime() + 5_000_000_000L
        while (marked() < count && System.nanoTime() < until) Thread.sleep(10)
    }

    @BeforeTest
    fun connect() {
        FakeDiscord.received("READY", """{"guilds":[]}""")
        board.set(switch, true)
        Views.connect { frames += it }
    }

    @AfterTest
    fun turnOff() = board.set(switch, false)

    @Test
    fun `adds Mark All after More Options when Discord leaves out Mark As Read`() {
        rail(1, moreOptions)
        assertEquals(listOf("menu-row-more-options", "bliola.mark-all-servers-read"), menuRows().map { it.accessibilityId })
    }

    @Test
    fun `does not copy a disabled Mark As Read into Mark All`() {
        rail(1, menuRow("mark-as-read", "ic_mana_envelope", "enabled" to wire(false), "opacity" to wire(0.5)), moreOptions)
        assertNull(markAll().props["enabled"])
        assertNull(markAll().props["opacity"])
    }

    @Test
    fun `styles Mark All as the menu's last row, and More Options as a row before it`() {
        val markAsRead = menuRow("mark-as-read", "ic_mana_envelope", "radiusTopLeft" to wire(12.0), "borderWidth" to wire(1.0))
        rail(1, markAsRead, menuRow("more-options", "ic_mana_settings", "radiusBottomLeft" to wire(12.0)))
        val (more, all) = menuRows().drop(1)
        assertEquals(listOf(wire(1.0), wire(0.0)), listOf(more.props["borderWidth"], more.props["radiusBottomLeft"]))
        assertEquals(listOf(wire(0.0), wire(0.0), wire(12.0)), listOf(all.props["borderWidth"], all.props["radiusTopLeft"], all.props["radiusBottomLeft"]))
    }

    // Each pass acks every server, so a second pass while one runs would send Discord each ack twice.
    @Test
    fun `marks each server once however often Mark All is pressed during a pass`() {
        rail(2, moreOptions)
        press(markAll())
        press(markAll())
        awaitMarked(2)
        Thread.sleep(SPACING_MS + 200)
        assertEquals(2, marked())
    }

    /** Presses Mark All in a rail that draws the servers 1 and 2, and returns the others asked for, in order. */
    private fun ackedElsewhere(status: Int = 204): List<String> {
        FakeDiscord.request("GET", "https://discord.com/api/v9/users/@me")
        val queued = CopyOnWriteArrayList<ByteArray>()
        val asked = CopyOnWriteArrayList<String>()
        Phoenix.connect(enqueue = { queued += it }, call = { frame ->
            val request = OwnCalls.request(frame)
            asked += request.method + " " + request.url.substringAfter("/v9/")
            Host.send(Http(id = request.id, status = status))
            queued.forEach { FakeDiscord.deliver(it) }
            queued.clear()
        })
        rail(2, moreOptions)
        press(markAll())
        awaitMarked(2)
        Thread.sleep(3 * SPACING_MS + 300)
        assertEquals(2, marked())
        return asked.sorted()
    }

    @Test
    fun `asks Discord to mark each server that the rail does not draw`() {
        FakeDiscord.received("READY", """{"guilds":[{"id":"1"},{"id":"2"},{"id":"3"},{"id":"4","unavailable":true},{"id":"5"}]}""")
        FakeDiscord.received("GUILD_CREATE", """{"id":"6"}""")
        FakeDiscord.received("GUILD_DELETE", """{"id":"5"}""")
        assertEquals(listOf("POST guilds/3/ack", "POST guilds/4/ack", "POST guilds/6/ack"), ackedElsewhere())
    }

    // Asking on after a rate limit would only extend it.
    @Test
    fun `stops asking once Discord refuses`() {
        FakeDiscord.received("READY", """{"guilds":[{"id":"3"},{"id":"4"}]}""")
        assertEquals(1, ackedElsewhere(status = 429).size)
    }

    @Test
    fun `asks Discord for nothing while the read state stays on the phone`() {
        FakeDiscord.received("READY", """{"guilds":[{"id":"3"}]}""")
        board.set(localReads, true)
        try {
            assertEquals(emptyList(), ackedElsewhere())
        } finally {
            board.set(localReads, false)
        }
    }

    @Test
    fun `stops marking once the switch is off`() {
        rail(3, moreOptions)
        press(markAll())
        board.set(switch, false)
        Thread.sleep(2 * SPACING_MS + 200)
        assertTrue(marked() <= 1)
    }

    companion object {
        private const val SPACING_MS = 500L
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var switch: Switch
        private lateinit var localReads: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            switch = board.add("markAllServersRead", "Test", "Mark all servers read", "", default = false, Applies.AT_ONCE)
            markAllServersRead(switch)
            localReads = board.add("localReadState", "Test", "Local read state", "", default = false, Applies.AT_ONCE)
                .also(::localReadState)
        }
    }
}
