// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.BeforeClass

class JumpToFirstMessageTest {
    private fun props(vararg entries: Pair<String, WireValue>): Map<Int, WireValue> =
        entries.associate { (name, value) -> FakeDiscord.VIEW_PROPS.indexOf(name) to value }

    /** Opens [channel] of server 7, or of direct messages, scrolled up so Jump To Present shows. */
    private fun openChannel(channel: String, inServer: Boolean) {
        Views.reset()
        val bytes = ViewBatch()
            .create(1, "view", props("accessibilityId" to wire("navigation.server:7"), "accessibilitySelected" to wire(inServer)))
            .create(2, "view", props("accessibilityId" to wire("navigation.channel:$channel"), "accessibilitySelected" to wire(true)))
            .create(3, "view", props("accessibilityId" to wire("floating-nav-slot")))
            .create(4, "view", props("on" to WireValue.Array(listOf(wire("press")))))
            .create(5, "image", props("uri" to wire("res://ic_mana_arrow_large_down")))
            .children(3, listOf(4))
            .children(4, listOf(5))
            .bytes()
        Views.render(bytes, bytes.size)
    }

    /** The links Discord is asked to open when the button is pressed. */
    private fun pressFirstMessage(): List<String> {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(Views.all(view { accessibilityId("bliola.first-message") }).single(), "press", WireValue.Record())
        val queued = mutableListOf<String>()
        Phoenix.connect(enqueue = { queued += it.decodeToString() }, call = { })
        Views.dispatch(frame)
        return queued.mapNotNull { LINK.find(it)?.value }
    }

    @Test
    fun `opens the link to the channel's own id in the open server or in direct messages`() {
        board.set(jumpSwitch, true)
        try {
            openChannel("8", inServer = true)
            assertEquals(listOf("https://discord.com/channels/7/8/8"), pressFirstMessage())
            openChannel("9", inServer = false)
            assertEquals(listOf("https://discord.com/channels/@me/9/9"), pressFirstMessage())
        } finally {
            board.set(jumpSwitch, false)
        }
    }

    companion object {
        private val LINK = Regex("https://discord\\.com/channels/[^/]+/\\d+/\\d+")
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var jumpSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            jumpSwitch = board.add("jumpToFirstMessage", "Chat", "Jump to first message", "", default = false, Applies.AT_ONCE)
                .also(::jumpToFirstMessage)
        }
    }
}
