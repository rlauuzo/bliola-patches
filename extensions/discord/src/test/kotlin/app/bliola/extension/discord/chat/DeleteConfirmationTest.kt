// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.SameFrame
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.BeforeClass

class DeleteConfirmationTest {
    private val presses = WireValue.Array(listOf(wire("press")))

    private fun props(vararg entries: Pair<String, WireValue>): Map<Int, WireValue> =
        entries.associate { (name, value) -> FakeDiscord.VIEW_PROPS.indexOf(name) to value }

    /** Taps Delete in a message's action sheet, as Discord sends the tap. */
    private fun tapDelete() {
        val bytes = ViewBatch().create(DELETE_NODE, "view", props("accessibilityId" to wire("message.actions.delete"), "on" to presses)).bytes()
        Views.render(bytes, bytes.size)
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(Views.all(view { accessibilityId("message.actions.delete") }).single(), "press", WireValue.Record())
        SameFrame.dispatch(frame)
    }

    /**
     * Shows a new delete confirmation, its preview with the message's timestamp, and returns whether its primary
     * action was pressed. Each confirmation gets views of its own, as each one Discord opens does.
     */
    private fun confirmationAccepted(): Boolean {
        val modal = nextNode
        nextNode += 4
        val pressed = mutableListOf<ByteArray>()
        Views.connect { pressed += it }
        val bytes = ViewBatch()
            .create(modal, "modal", emptyMap())
            .create(modal + 1, "view", props("accessibilityId" to wire("alert-action:0"), "on" to presses))
            .create(modal + 2, "view", props("accessibilityId" to wire("alert-message-preview")))
            .create(modal + 3, "text", props("accessibilityId" to wire("message.timestamp:1")))
            .children(modal, listOf(modal + 1, modal + 2))
            .children(modal + 2, listOf(modal + 3))
            .bytes()
        Views.reset()
        Views.render(bytes, bytes.size)
        return pressed.flatMap { ViewBatch.eventNodes(it, PRESS) } == listOf(modal + 1)
    }

    private fun withSwitch(test: () -> Unit) {
        board.set(deleteSwitch, true)
        try {
            test()
        } finally {
            board.set(deleteSwitch, false)
        }
    }

    @Test
    fun `accepts the confirmation a tap on Delete opens`() = withSwitch {
        tapDelete()
        assertTrue(confirmationAccepted())
    }

    @Test
    fun `leaves a confirmation no Delete tap opened`() = withSwitch {
        assertFalse(confirmationAccepted())
    }

    @Test
    fun `accepts only one confirmation for one tap on Delete`() = withSwitch {
        tapDelete()
        assertTrue(confirmationAccepted())
        assertFalse(confirmationAccepted())
    }

    @Test
    fun `leaves the confirmation while the switch is off`() {
        tapDelete()
        assertFalse(confirmationAccepted())
    }

    companion object {
        private val PRESS = FakeDiscord.VIEW_PROPS.indexOf("press")
        private const val DELETE_NODE = 1
        private var nextNode = 10
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var deleteSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            deleteSwitch = board.add("deleteWithoutConfirmation", "Chat", "Delete without confirmation", "", default = false, Applies.AT_ONCE)
                .also(::deleteWithoutConfirmation)
        }
    }
}
