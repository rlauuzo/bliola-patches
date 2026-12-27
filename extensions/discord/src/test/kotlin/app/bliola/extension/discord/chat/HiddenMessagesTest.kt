// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.discord.MessageType
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class HiddenMessagesTest {
    @BeforeTest
    fun turnOn() = board.set(system, true)

    @AfterTest
    fun turnOff() {
        board.set(system, false)
        board.set(blocked, false)
    }

    private fun message(type: MessageType, author: String = "4") = """{"id":"1","channel_id":"9","type":${type.value},"author":{"id":"$author"},"content":""}"""

    private fun shown(event: String, message: String) =
        FakeDiscord.deliver(FakeDiscord.gatewayFrame("""{"t":"$event","s":1,"op":0,"d":$message}""")) != null

    /** Which messages of a page of history Phoenix can read, by their place in it. */
    private fun readable(vararg page: String) = FakeDiscord.history("[${page.joinToString()}]").objects().map { it.has("id") }

    @Test
    fun `hides lines that only announce something`() {
        listOf(
            MessageType.USER_JOIN, MessageType.CHANNEL_PINNED_MESSAGE, MessageType.PREMIUM_GUILD_SUBSCRIPTION_TIER_3, MessageType.RECIPIENT_ADD
        ).forEach { assertFalse(shown("MESSAGE_CREATE", message(it)), "$it is shown") }
    }

    // A thread's first message, a missed call and an AutoMod alert have types of their own too.
    @Test
    fun `keeps what people write and what they may act on`() {
        listOf(
            MessageType.DEFAULT, MessageType.REPLY, MessageType.CHAT_INPUT_COMMAND, MessageType.CONTEXT_MENU_COMMAND,
            MessageType.THREAD_STARTER_MESSAGE, MessageType.THREAD_CREATED, MessageType.CALL, MessageType.POLL_RESULT,
            MessageType.AUTO_MODERATION_ACTION
        ).forEach { assertTrue(shown("MESSAGE_CREATE", message(it)), "$it is hidden") }
        assertTrue(shown("MESSAGE_UPDATE", """{"id":"1","channel_id":"9","content":"edited"}"""), "an update without a type is dropped")
    }

    @Test
    fun `leaves a message Phoenix can't read for each line it hides in a page`() {
        assertEquals(listOf(true, false, true), readable(message(MessageType.DEFAULT), message(MessageType.USER_JOIN), message(MessageType.REPLY)))
    }

    // Phoenix takes a page without a message it can read as the end of the channel.
    @Test
    fun `leaves a page alone that the switches together would leave nothing of`() {
        board.set(blocked, true)
        val join = message(MessageType.USER_JOIN)
        val fromBlocked = message(MessageType.DEFAULT, author = "2")
        assertEquals(listOf(true, true), readable(join, fromBlocked))
        assertEquals(listOf(false, false, true), readable(join, fromBlocked, message(MessageType.DEFAULT)))
    }

    @Test
    fun `hides nothing while the switch is off`() {
        board.set(system, false)
        assertTrue(shown("MESSAGE_CREATE", message(MessageType.USER_JOIN)))
        assertEquals(listOf(true, true), readable(message(MessageType.DEFAULT), message(MessageType.USER_JOIN)))
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var system: Switch
        private lateinit var blocked: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            system = board.add("hideSystemMessages", "Chat", "Hide system messages", "", default = false, Applies.AT_ONCE)
                .also(::hideSystemMessages)
            blocked = board.add("hideBlockedMessages", "Chat", "Hide blocked messages", "", default = false, Applies.AT_ONCE)
                .also { hideBlockedMessages(it, setOf("2")) { } }
        }
    }
}
