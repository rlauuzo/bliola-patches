// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SwitchBoardTest {
    private val stored = HashMap<String, Boolean>()
    private var refreshes = 0

    /** The board of a launch, which reads what earlier launches stored. */
    private fun launch() = SwitchBoard(stored::get, stored::put) { refreshes++ }

    private val board = launch()

    private fun SwitchBoard.reactions(default: Boolean = false) =
        add("hideReactions", "Hide reactions", "Hides the reactions on messages.", default, Applies.AFTER_RESTART)

    private fun SwitchBoard.giftButton(default: Boolean = true) =
        add("hideGiftButton", "Hide gift button", "Hides the gift button.", default, Applies.AT_ONCE)

    @Test
    fun `starts at the default until a value is stored, then at the stored one`() {
        assertTrue(board.giftButton(default = true).saved)

        stored["hideGiftButton"] = false

        assertFalse(launch().giftButton(default = true).saved)
    }

    @Test
    fun `keeps a feature that applies after a restart as it was at launch`() {
        val reactions = board.reactions(default = false)

        board.set(reactions, true)

        assertTrue(reactions.saved)
        assertFalse(reactions.enabled)
    }

    @Test
    fun `turns a feature that applies at once off at once`() {
        val giftButton = board.giftButton(default = true)

        board.set(giftButton, false)

        assertFalse(giftButton.enabled)
    }

    @Test
    fun `starts the next launch with the value set`() {
        board.set(board.reactions(default = false), true)

        val next = launch().reactions(default = false)

        assertTrue(next.saved)
        assertTrue(next.enabled)
    }

    @Test
    fun `waits for a restart only while a feature that needs one acts otherwise than its switch`() {
        val reactions = board.reactions(default = false)
        val giftButton = board.giftButton(default = true)
        assertFalse(board.pendingRestart)

        board.set(giftButton, false)
        assertFalse(board.pendingRestart)

        board.set(reactions, true)
        assertTrue(board.pendingRestart)

        board.set(reactions, false)
        assertFalse(board.pendingRestart)
    }

    @Test
    fun `refreshes Phoenix only for a feature that applies at once`() {
        board.set(board.giftButton(), false)
        board.set(board.reactions(), true)

        assertEquals(1, refreshes)
    }

    // Each switch patch puts its call first, so switches are added in the reverse order of the patches.
    @Test
    fun `lists switches by label whatever order they were added in`() {
        board.reactions()
        board.giftButton()

        assertEquals(listOf("Hide gift button", "Hide reactions"), board.switches.map { it.label })
    }
}
