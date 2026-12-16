// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.layout

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.BeforeClass

class RowsTest {
    private fun prop(name: String) = FakeDiscord.VIEW_PROPS.indexOf(name)

    /**
     * Renders a list of [children], each a row's id or [SEPARATOR], with the row "target" hidden, and returns the
     * children Phoenix still shows.
     */
    private fun visible(vararg children: String): List<String> {
        val batch = ViewBatch().create(1, "stack", emptyMap())
        children.forEachIndexed { index, child ->
            val props = if (child == SEPARATOR) emptyMap() else mapOf(prop("accessibilityId") to wire(child), prop("role") to wire("button"))
            batch.create(index + 2, "view", props)
        }
        val bytes = batch.children(1, children.indices.map { it + 2 }).bytes()
        Views.reset()
        val rendered = ViewBatch.props(Views.render(bytes, bytes.size))
        return children.filterIndexed { index, _ -> rendered[index + 2]?.get(prop("hidden")) != wire(true) }
    }

    @Test
    fun `hides a row with the separator after it`() =
        assertEquals(listOf("a", SEPARATOR, "c"), visible("a", SEPARATOR, "target", SEPARATOR, "c"))

    @Test
    fun `hides the separator before the last row of a list`() =
        assertEquals(listOf("a"), visible("a", SEPARATOR, "target"))

    @Test
    fun `keeps the rows next to it in a list with borders`() {
        assertEquals(listOf("a", "c"), visible("a", "target", "c"))
        assertEquals(listOf("a", "b"), visible("a", "b", "target"))
    }

    companion object {
        private const val SEPARATOR = "-"

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            hideRow(view { accessibilityId("target") })
        }
    }
}
