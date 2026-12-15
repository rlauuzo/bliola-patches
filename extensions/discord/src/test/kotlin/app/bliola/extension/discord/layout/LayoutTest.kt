// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.layout

import app.bliola.extension.discord.phoenix.handleGatewayFrames
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.host.event.Ws
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.BeforeClass

class LayoutTest {
    /** The event as Discord queues it for Phoenix. */
    private fun frame(payload: String, rawLength: Long? = 40): ByteArray {
        lateinit var frame: ByteArray
        Phoenix.connect(enqueue = { frame = it }, call = { })
        Host.send(Ws(id = 1, event = "binary", rawLength = rawLength, payload = payload.toByteArray()))
        return frame
    }

    private fun deliver(frame: ByteArray) = Host.deliver(frame).also { Host.delivered() }

    /** The message Phoenix gets when the server sends [fields]. */
    private fun received(fields: String): JSONObject {
        val delivered = assertNotNull(deliver(frame("""{"t":"MESSAGE_CREATE","s":1,"op":0,"d":{"id":"1",$fields}}"""))).decodeToString()
        return JSONObject(delivered.substring(delivered.indexOf('{'))).getJSONObject("d")
    }

    @Test
    fun `removes the reactions of a message and keeps the rest`() {
        val message = received(""""content":"hello","reactions":[{"count":1}]""")

        assertNull(message.optJSONArray("reactions"))
        assertEquals("hello", message.getString("content"))
    }

    // Messages Phoenix loaded before the switch turned off keep theirs removed until Discord restarts.
    @Test
    fun `keeps removing reactions after their switch turns off`() {
        board.set(reactionsSwitch, false)
        try {
            assertNull(received(""""reactions":[{"count":1}]""").optJSONArray("reactions"))
        } finally {
            board.set(reactionsSwitch, true)
        }
    }

    @Test
    fun `drops reactions added later, alone or many at once`() {
        assertNull(deliver(frame("""{"t":"MESSAGE_REACTION_ADD","s":2,"op":0,"d":{}}""")))
        assertNull(deliver(frame("""{"t":"MESSAGE_REACTION_ADD_MANY","s":3,"op":0,"d":{}}""")))
    }

    @Test
    fun `removes link cards and keeps those of emoji and stickers`() {
        val emoji = "https://cdn.discordapp.com/emojis/1.webp"

        val embeds = received(""""embeds":[{"url":"https://example.com"},{"url":"$emoji"},{"title":"no link"}]""").getJSONArray("embeds")

        assertEquals(listOf(emoji), (0 until embeds.length()).map { embeds.getJSONObject(it).getString("url") })
    }

    @Test
    fun `turns a reply into a plain message`() {
        val reply = received(""""type":19,"message_reference":{"message_id":"2"},"referenced_message":{"id":"2"}""")

        assertEquals(0, reply.getInt("type"))
        assertNull(reply.optJSONObject("message_reference"))
        assertNull(reply.optJSONObject("referenced_message"))
    }

    // A forwarded message also has a reference, which holds what it shows.
    @Test
    fun `keeps the reference of a message that is not a reply`() {
        assertNotNull(received(""""type":0,"message_reference":{"type":1,"message_id":"2"}""").optJSONObject("message_reference"))
    }

    @Test
    fun `removes activity invites`() {
        val message = received(""""activity":{"type":1},"application":{"id":"3"}""")

        assertNull(message.optJSONObject("activity"))
        assertNull(message.optJSONObject("application"))
    }

    /** The quests Phoenix gets when the server lists one. */
    private fun quests(): JSONArray {
        lateinit var request: ByteArray
        lateinit var response: ByteArray
        Phoenix.connect(enqueue = { response = it }, call = { request = it })
        Host.call(Networking.Request, Networking.Request(7, "GET", "https://discord.com/api/v9/quests/@me", emptyList(), payload = byteArrayOf()))
        Host.invoke(request)
        Host.send(Http(id = 7, status = 200, payload = """{"quests":[{"id":"1"}]}""".toByteArray()))

        val delivered = assertNotNull(deliver(response)).decodeToString()
        return JSONObject(delivered.substring(delivered.indexOf('{'))).getJSONArray("quests")
    }

    @Test
    fun `empties the list of quests`() {
        assertEquals(0, quests().length())
    }

    // Quests Phoenix loaded stay as they were until Discord restarts.
    @Test
    fun `keeps emptying quests after their switch turns off`() {
        board.set(questsSwitch, false)
        try {
            assertEquals(0, quests().length())
        } finally {
            board.set(questsSwitch, true)
        }
    }

    @Test
    fun `passes on other events and frames Discord left compressed`() {
        val typing = frame("""{"t":"TYPING_START","s":4,"op":0,"d":{}}""")
        assertContentEquals(typing, deliver(typing))

        val compressed = frame("""{"t":"MESSAGE_REACTION_ADD","s":5,"op":0,"d":{}}""", rawLength = null)
        assertContentEquals(compressed, deliver(compressed))
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var reactionsSwitch: Switch
        private lateinit var questsSwitch: Switch

        private fun switch(key: String, applies: Applies) = board.add(key, key, "", default = true, applies)

        @BeforeClass
        @JvmStatic
        fun install() {
            // The runtime lists the calls and events it uses, but not their modules.
            val names = Phoenix::class.java.getResource("/META-INF/phoenix/host-names.txt")!!.readText().lines() + "Networking"
            Phoenix.install(names.toTypedArray(), emptyArray())
            handleGatewayFrames()
            reactionsSwitch = switch("hideReactions", Applies.AFTER_RESTART).also(::hideReactions)
            hideLinkCards(switch("hideLinkCards", Applies.AFTER_RESTART))
            hideReplyPreviews(switch("hideReplyPreviews", Applies.AFTER_RESTART))
            hideActivityInvites(switch("hideActivityInvites", Applies.AFTER_RESTART))
            questsSwitch = switch("hideQuests", Applies.AFTER_RESTART).also(::hideQuests)
        }
    }
}
