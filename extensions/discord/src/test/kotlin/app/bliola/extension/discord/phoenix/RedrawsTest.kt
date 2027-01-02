// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.reseam.discord.phoenix.ui.KeyedIds
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.copy
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.BeforeClass

class RedrawsTest {
    private val queue = RedrawQueue()

    private fun draw() {
        fun message(id: String) = node("view", "accessibilityId" to wire(id), children = listOf(node("text")))
        val root = node("view", children = listOf(message("redraws.asked:1"), message("redraws.other:1")))
        label = "old"
        render(root)
    }

    private fun labels(batch: ByteArray) = ViewBatch.props(batch).mapValues { (_, props) -> props["accessibilityLabel"] }

    @Test
    fun `runs the rules again on the views of a component, and not on other views or copies`() {
        draw()
        label = "new"
        Redraws.request(listOf(ASKED))
        assertEquals(mapOf(ASKED_TEXT to wire("new")), labels(queue.draw().single()))
    }

    @Test
    fun `draws together what is asked for before the guest's thread gets to it`() {
        draw()
        label = "new"
        Redraws.request(listOf(ASKED))
        Redraws.request(listOf(OTHER))
        Redraws.request(listOf(ASKED))
        assertEquals(mapOf(ASKED_TEXT to wire("new"), OTHER_TEXT to wire("new")), labels(queue.draw().single()))
    }

    companion object {
        // By their place in the tree, from 1.
        private const val ASKED_TEXT = 3
        private const val OTHER_TEXT = 5
        private val TEXT = view { kind("text") }
        private val ASKED = KeyedIds("redraws.asked:").part(TEXT)
        private val OTHER = KeyedIds("redraws.other:").part(TEXT)
        private var label = ""

        @JvmStatic
        @BeforeClass
        fun install() {
            FakeDiscord.install()
            for (component in listOf(ASKED, OTHER)) Views.edit(component) { accessibilityLabel = label }
            Views.append(KeyedIds("redraws.asked:")) { message, _ -> message.find(TEXT)?.let { copy(it) } }
        }
    }
}
