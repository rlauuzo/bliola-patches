// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.reseam.discord.phoenix.ui.KeyedIds
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.BeforeClass

private const val CHAT = 2
private const val ROW = 3
private const val NEW_ROW = 4

class RevivedViewsTest {
    private fun row(message: Int) = node("view", "accessibilityId" to wire("revived.row:$message"))

    /** The label of each view Discord gets back from [batch]. */
    private fun labels(batch: ViewBatch) =
        ViewBatch.props(Views.render(batch.bytes(), batch.bytes().size)).mapNotNull { (node, props) -> props["accessibilityLabel"]?.let { node to it } }.toMap()

    // Discord deletes a chat as it starts to slide out, and brings the same views back when the user returns before it
    // is gone.
    @Test
    fun `edits the views of a chat that Discord brings back`() {
        render(node("view", children = listOf(node("view", "exitRevive" to wire(true), children = listOf(row(60))))))
        labels(ViewBatch().delete(listOf(CHAT, ROW)))

        val back = ViewBatch().revive(CHAT).create(NEW_ROW, "view", row(61).props).children(CHAT, listOf(ROW, NEW_ROW))
        assertEquals(wire("edited"), labels(back)[NEW_ROW])
        assertEquals(wire("edited"), labels(ViewBatch().update(ROW, mapOf("accessibilityLabel" to wire("Discord's"))))[ROW])
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun install() {
            FakeDiscord.install()
            Views.edit(KeyedIds("revived.row:")) { accessibilityLabel = "edited" }
        }
    }
}
