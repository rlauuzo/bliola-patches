// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.OwnCalls
import app.bliola.extension.discord.phoenix.chatBody
import app.bliola.extension.discord.phoenix.node
import app.bliola.extension.discord.phoenix.render
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class JumpToFirstMessageTest {
    /**
     * Opens [channel] scrolled up so Jump To Present shows, beside the navigation items [navigation], each an
     * accessibility id and whether it shows selected. Phoenix got the message it shows unless [known] is false.
     */
    private fun openChannel(channel: String, vararg navigation: Pair<String, Boolean>, known: Boolean = true) {
        val message = "9$channel"
        if (known) FakeDiscord.received("MESSAGE_CREATE", """{"id":"$message","channel_id":"$channel"}""")
        val slot = node(
            "view", "accessibilityId" to wire("floating-nav-slot"), "margin" to SLOT_MARGIN,
            children = listOf(
                node(
                    "view", "on" to WireValue.Array(listOf(wire("press"))), "height" to wire(40.0),
                    children = listOf(node("image", "uri" to wire("res://ic_mana_arrow_large_down")))
                )
            )
        )
        val items = navigation.map { (id, selected) -> node("view", "accessibilityId" to wire(id), "accessibilitySelected" to wire(selected)) }
        render(node("view", children = items + chatBody(listOf(message), slot)))
    }

    private fun slot() = Views.all(view { accessibilityId("floating-nav-slot") }).single()

    private fun firstMessageButtons() = Views.all(view { accessibilityId("bliola.first-message") })

    /**
     * The links Discord is asked to open when the button is pressed and it says that the channel is in [server], or in none.
     * It answers after [meanwhile].
     */
    private fun pressFirstMessage(server: String?, meanwhile: () -> Unit = { }): List<String> {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(firstMessageButtons().single(), "press", WireValue.Record())
        val requests = mutableListOf<Networking.Request>()
        val queued = mutableListOf<ByteArray>()
        Phoenix.connect(enqueue = { queued += it }, call = { requests += OwnCalls.request(it) })
        Views.dispatch(frame)
        meanwhile()
        // What happened meanwhile may have connected Phoenix elsewhere.
        Phoenix.connect(enqueue = { queued += it }, call = { })
        requests.forEach { request ->
            val channel = JSONObject().put("id", request.url.substringAfter("/channels/")).putOpt("guild_id", server)
            Host.send(Http(id = request.id, status = 200, payload = channel.toString().toByteArray()))
        }
        queued.toList().forEach(FakeDiscord::deliver)
        return queued.mapNotNull { LINK.find(it.decodeToString())?.value }
    }

    private fun withSwitch(test: () -> Unit) {
        board.set(jumpSwitch, true)
        try {
            test()
        } finally {
            board.set(jumpSwitch, false)
        }
    }

    @Test
    fun `grows Jump To Present's slot upward to hold a second button`() = withSwitch {
        openChannel("8")
        // A 40 tall button twice with the 8 gap between, and the top margin pulled up by that and the bottom margin.
        assertEquals(
            mapOf("margin" to WireValue.Rect(0f, -104f, 0f, 16f), "height" to wire(88.0), "direction" to wire("column"), "justify" to wire("end")),
            slot().props.filterKeys { it in setOf("margin", "height", "direction", "justify") }
        )
    }

    @Test
    fun `adds an up arrow copy of Jump To Present at the top of its slot`() = withSwitch {
        openChannel("8")
        val (original, copy) = slot().children
        assertEquals(listOf(wire("res://ic_mana_arrow_large_down")), original.children.map { it.props["uri"] })
        assertEquals(wire("Jump to first message"), copy.props["accessibilityLabel"])
        assertEquals(wire(true), copy.props["absolute"])
        assertEquals(wire("top|start"), copy.props["gravity"])
        assertEquals(listOf(wire("res://ic_mana_arrow_large_up")), copy.children.map { it.props["uri"] })
    }

    @Test
    fun `leaves Jump To Present alone while the switch is off`() {
        openChannel("8")
        val slot = slot()
        assertEquals(mapOf("accessibilityId" to wire("floating-nav-slot"), "margin" to SLOT_MARGIN), slot.props)
        assertEquals(1, slot.children.size)
        assertTrue(firstMessageButtons().isEmpty())
    }

    @Test
    fun `opens the link to the channel's own id in its server or in direct messages, whatever the navigation shows`() = withSwitch {
        openChannel("8", "navigation.server:7" to true)
        assertEquals(listOf("https://discord.com/channels/6/8/8"), pressFirstMessage(server = "6"))
        openChannel("9", "navigation.server:7" to true, "navigation.channel:8" to true)
        assertEquals(listOf("https://discord.com/channels/@me/9/9"), pressFirstMessage(server = null))
    }

    @Test
    fun `opens nothing when the user left the chat before Discord answered`() = withSwitch {
        openChannel("8", "navigation.server:7" to true)
        assertEquals(emptyList(), pressFirstMessage(server = "7") { openChannel("9", "navigation.messages" to true) })
    }

    @Test
    fun `opens the link once the messages of a chat drawn from Discord's cache arrive`() = withSwitch {
        openChannel("12", "navigation.messages" to true, "navigation.channel:8" to true, known = false)
        assertEquals(emptyList(), pressFirstMessage(server = null))
        FakeDiscord.received("MESSAGE_CREATE", """{"id":"912","channel_id":"12"}""")
        assertEquals(listOf("https://discord.com/channels/@me/12/12"), pressFirstMessage(server = null))
    }

    companion object {
        private val LINK = Regex("https://discord\\.com/channels/[^/]+/\\d+/\\d+")
        private val SLOT_MARGIN = WireValue.Rect(0f, -56f, 0f, 16f)
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var jumpSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            jumpSwitch = board.add("jumpToFirstMessage", "Chat", "Jump to first message", "", default = false, Applies.AT_ONCE)
                .also(::jumpToFirstMessage)
            // Rest sends nothing before Discord's own first request.
            FakeDiscord.request("GET", "https://discord.com/api/v9/users/@me")
        }
    }
}
