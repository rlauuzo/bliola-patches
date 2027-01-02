// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.chatBody
import app.bliola.extension.discord.phoenix.node
import app.bliola.extension.discord.phoenix.onShareThread
import app.bliola.extension.discord.phoenix.render
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Ws
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class DraftPreviewTest {
    // What the last long press of Send queued for Phoenix.
    private val queued = mutableListOf<ByteArray>()

    /**
     * Signs in and opens a chat of [server], or of direct messages when it is null, with [draft] in the message box. The
     * chat shows [messages], and the channel list still shows a server's channel 8. With [serverOpen] false, the rail
     * shows the server without its selection.
     */
    private fun openChat(draft: String, server: String? = null, messages: List<String> = listOf("50"), serverOpen: Boolean = true) {
        FakeDiscord.received("READY", """{"user":{"id":"$USER","username":"me","discriminator":"0"}}""")
        val open = server?.let { "navigation.server:$it" } ?: "navigation.messages"
        val composer = node("input", "accessibilityId" to wire("composer"), "value" to wire(draft))
        val send = node("view", "accessibilityId" to wire("send"), "on" to WireValue.Array(listOf(wire("press"))))
        render(
            node(
                "view",
                children = listOf(open to serverOpen, "navigation.channel:8" to true)
                    .map { (id, selected) -> node("view", "accessibilityId" to wire(id), "accessibilitySelected" to wire(selected)) } +
                        chatBody(messages, node("view", children = listOf(composer, send)))
            )
        )
    }

    /** Long-presses Send. Returns whether Phoenix gets the event, and the gateway events it gets meanwhile. */
    private fun sendLongPress(): Pair<Boolean, List<JSONObject>> {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(Views.all(view { accessibilityId("send") }).single(), "longPress", WireValue.Record())
        queued.clear()
        Phoenix.connect(enqueue = { queued += it }, call = { })
        return (Views.dispatch(frame) != null) to gatewayEvents(queued)
    }

    private fun longPressSend() = sendLongPress().second

    private fun sendEvents() = Views.all(view { accessibilityId("send") }).single().props["on"]

    /** Whether Phoenix's request of [url] is answered as an unknown message without reaching Discord. */
    private fun answeredLocally(method: String, url: String, body: String = ""): Boolean {
        val (forwarded, reply) = FakeDiscord.request(method, "$API$url", body)
        return !forwarded && reply?.status == 404
    }

    /** Sends a message to channel 5 as Phoenix does, and returns the gateway events Phoenix gets meanwhile. */
    private fun sendMessage(): List<JSONObject> {
        val queued = mutableListOf<ByteArray>()
        val request = Networking.Request(7, "POST", "$API/channels/5/messages", emptyList(), payload = """{"content":"sent"}""".toByteArray())
        assertNotNull(Host.invoke(FakeDiscord.phoenixCall(Networking.Request, request) { queued += it }))
        return gatewayEvents(queued)
    }

    private fun gatewayEvents(frames: List<ByteArray>) = frames.map { it.decodeToString() }.filter { "\"t\":" in it }
        .map { JSONObject(it.substring(it.indexOf('{'))) }

    private fun List<JSONObject>.of(type: String) = filter { it.optString("t") == type }.map { it.getJSONObject("d") }

    private fun withSwitch(test: () -> Unit) {
        board.set(previewSwitch, true)
        try {
            test()
        } finally {
            board.set(previewSwitch, false)
            sendMessage()
        }
    }

    @Test
    fun `shows the draft as a message only the user sees in the open channel`() = withSwitch {
        openChat("hello")
        val created = longPressSend().of("MESSAGE_CREATE").single()
        assertEquals("hello", created.getString("content"))
        assertEquals("5", created.getString("channel_id"))
        assertEquals(USER, created.getJSONObject("author").getString("id"))
        assertEquals(EPHEMERAL, created.getLong("flags") and EPHEMERAL)
    }

    @Test
    fun `asks Discord for long presses of Send`() = withSwitch {
        openChat("hello")
        assertEquals(WireValue.Array(listOf(wire("press"), wire("longPress"))), sendEvents())
    }

    @Test
    fun `puts the preview in the open server, as Discord's own messages there are`() = withSwitch {
        openChat("hello", server = "7")
        assertEquals("7", longPressSend().of("MESSAGE_CREATE").single().getString("guild_id"))
        assertEquals(listOf("7"), sendMessage().of("MESSAGE_DELETE").map { it.getString("guild_id") })
        openChat("hello")
        assertFalse(longPressSend().of("MESSAGE_CREATE").single().has("guild_id"))
        openChat("hello", server = "7")
        openChat("hello", server = "7", serverOpen = false)
        assertFalse(longPressSend().of("MESSAGE_CREATE").single().has("guild_id"))
    }

    // Phoenix takes events only from the connection it has open. The share page signs in on one of its own.
    @Test
    fun `shows the preview on the connection Discord resumed, not on the share page's`() = withSwitch {
        openChat("hello")
        FakeDiscord.deliver(FakeDiscord.gatewayFrame("""{"t":"RESUMED","s":1,"op":0,"d":{}}""", socket = 2))
        onShareThread { FakeDiscord.deliver(FakeDiscord.gatewayFrame("""{"t":"READY","s":1,"op":0,"d":{}}""", socket = 3)) }
        longPressSend()
        sockets.clear()
        queued.forEach(FakeDiscord::deliver)
        assertEquals(listOf(2), sockets)
    }

    @Test
    fun `keeps the preview when the share page sends a message and removes it when the chat does`() = withSwitch {
        openChat("hello")
        val preview = longPressSend().of("MESSAGE_CREATE").single().getString("id")
        assertEquals(emptyList(), onShareThread(::sendMessage).of("MESSAGE_DELETE"))
        assertEquals(listOf(preview), sendMessage().of("MESSAGE_DELETE").map { it.getString("id") })
    }

    @Test
    fun `keeps the user through a Ready without one`() = withSwitch {
        openChat("hello")
        FakeDiscord.received("READY", "{}")
        assertEquals(USER, longPressSend().of("MESSAGE_CREATE").single().getJSONObject("author").getString("id"))
    }

    @Test
    fun `shows the user as their last update left them`() = withSwitch {
        openChat("hello")
        FakeDiscord.received("USER_UPDATE", """{"id":"$USER","username":"renamed","discriminator":"0"}""")
        assertEquals("renamed", longPressSend().of("MESSAGE_CREATE").single().getJSONObject("author").getString("username"))
    }

    @Test
    fun `shows the user as Discord sent it when a later feature edits it in place`() = withSwitch {
        renameInReady = true
        try {
            openChat("hello")
        } finally {
            renameInReady = false
        }
        assertEquals("me", longPressSend().of("MESSAGE_CREATE").single().getJSONObject("author").getString("username"))
    }

    @Test
    fun `answers every request that names the preview without Discord`() = withSwitch {
        openChat("hello")
        val id = longPressSend().of("MESSAGE_CREATE").single().getString("id")
        assertTrue(answeredLocally("DELETE", "/channels/5/messages/$id"))
        assertTrue(answeredLocally("POST", "/channels/5/messages/$id/ack", "{}"))
        assertTrue(answeredLocally("POST", "/channels/5/messages", """{"content":"hi","message_reference":{"message_id":"$id"}}"""))
        assertTrue(FakeDiscord.request("GET", "$API/channels/5").forwarded)
    }

    @Test
    fun `removes the preview when another replaces it or a message is sent`() = withSwitch {
        openChat("hello")
        val first = longPressSend().of("MESSAGE_CREATE").single().getString("id")
        openChat("hello again")
        val events = longPressSend()
        assertEquals(listOf(first), events.of("MESSAGE_DELETE").map { it.getString("id") })
        val second = events.of("MESSAGE_CREATE").single().getString("id")

        assertEquals(listOf(second), sendMessage().of("MESSAGE_DELETE").map { it.getString("id") })
    }

    @Test
    fun `leaves the long press to Discord while the message box is empty`() = withSwitch {
        openChat("")
        val (delivered, events) = sendLongPress()
        assertTrue(delivered)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `leaves the long press to Discord while the chat's channel is unknown`() = withSwitch {
        openChat("hello", messages = listOf("70"))
        val (delivered, events) = sendLongPress()
        assertTrue(delivered)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `shows no preview when the chat's messages come from two channels`() = withSwitch {
        openChat("hello", messages = listOf("60", "50"))
        assertTrue(longPressSend().isEmpty())
    }

    // A thread has the id of the message it was started from.
    @Test
    fun `shows the preview in a thread that opens with a message of its parent channel`() = withSwitch {
        openChat("hello", messages = listOf("50", "51"))
        assertEquals("50", longPressSend().of("MESSAGE_CREATE").single().getString("channel_id"))
    }

    @Test
    fun `shows the preview in a chat of saved messages once Phoenix asks for the ones around them`() = withSwitch {
        for ((query, message) in listOf("after" to "80", "before" to "81")) {
            FakeDiscord.response("$API/channels/8/messages?limit=50&$query=$message", """[{"id":"82","channel_id":"8"}]""")
            openChat("hello", messages = listOf(message))
            assertEquals("8", longPressSend().of("MESSAGE_CREATE").single().getString("channel_id"))
        }
    }

    @Test
    fun `shows the preview in a chat of saved messages before Phoenix asks for more`() = withSwitch {
        FakeDiscord.saved("""{"id":"90","channel_id":"8"}""")
        openChat("hello", messages = listOf("90"))
        assertEquals("8", longPressSend().of("MESSAGE_CREATE").single().getString("channel_id"))
    }

    @Test
    fun `keeps to the parent channel after Phoenix asked for the messages around the one its thread was started from`() = withSwitch {
        for (query in listOf("before", "after")) {
            FakeDiscord.response("$API/channels/70/messages?$query=70", """[{"id":"71","channel_id":"70"}]""")
            openChat("hello", messages = listOf("70", "50"))
            assertEquals("5", longPressSend().of("MESSAGE_CREATE").single().getString("channel_id"))
        }
    }

    @Test
    fun `leaves the long press to Discord while the switch is off`() {
        openChat("hello")
        val (delivered, events) = sendLongPress()
        assertTrue(delivered)
        assertTrue(events.isEmpty())
        assertEquals(WireValue.Array(listOf(wire("press"))), sendEvents())
    }

    companion object {
        private const val API = "https://discord.com/api/v9"
        private const val USER = "11"
        private const val EPHEMERAL = 1L shl 6
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var previewSwitch: Switch

        // The connection of each gateway event Phoenix gets.
        private val sockets = mutableListOf<Int>()

        @Volatile
        private var renameInReady = false

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            Host.onEvent(Ws) { sockets += it.id }
            previewSwitch = board.add("draftPreview", "Chat", "Draft preview", "", default = false, Applies.AT_ONCE)
                .also(::draftPreview)
            FakeDiscord.received("MESSAGE_CREATE", """{"id":"50","channel_id":"5"}""")
            FakeDiscord.received("MESSAGE_CREATE", """{"id":"60","channel_id":"6"}""")
            FakeDiscord.received("MESSAGE_CREATE", """{"id":"51","channel_id":"50"}""")
            Gateway.edit(Ready) { if (renameInReady) it.json.optJSONObject("user")?.put("username", "renamed") }
        }
    }
}
