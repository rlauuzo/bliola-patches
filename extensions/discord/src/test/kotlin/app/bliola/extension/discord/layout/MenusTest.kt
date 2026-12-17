// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.layout

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.BeforeClass

class MenusTest {
    /** A view named [name] for the test, with [props] and [children]. */
    private class Node(val name: String, val kind: String, val props: Map<String, WireValue>, val children: List<Node>)

    private fun node(name: String, kind: String = "view", vararg props: Pair<String, WireValue>, children: List<Node> = emptyList()) =
        Node(name, kind, props.toMap(), children)

    private val presses = "on" to WireValue.Array(listOf(wire("press")))
    private val button = "role" to wire("button")

    private fun icon(name: String) = node("$name icon", "image", "uri" to wire("res://$name"))

    private fun settingsRow(name: String, iconName: String) = node(name, "view", button, children = listOf(icon(iconName)))

    private fun uploadItem(name: String, iconName: String) = node(name, "view", presses, children = listOf(icon(iconName)))

    /** Renders [root] and returns the names of the views Phoenix still shows. */
    private fun visible(root: Node): Set<String> {
        val batch = ViewBatch()
        val ids = HashMap<Node, Int>()
        val parents = HashMap<Int, Int>()
        fun add(node: Node): Int {
            val id = ids.size + 1
            ids[node] = id
            batch.create(id, node.kind, node.props.mapKeys { FakeDiscord.VIEW_PROPS.indexOf(it.key) })
            val children = node.children.map(::add)
            children.forEach { parents[it] = id }
            if (children.isNotEmpty()) batch.children(id, children)
            return id
        }
        add(root)
        val bytes = batch.bytes()
        Views.reset()
        val rendered = ViewBatch.props(Views.render(bytes, bytes.size))
        fun shown(id: Int): Boolean =
            rendered[id]?.get(FakeDiscord.VIEW_PROPS.indexOf("hidden")) != wire(true) && parents[id]?.let(::shown) != false
        return ids.filterValues(::shown).keys.mapTo(HashSet()) { it.name }
    }

    private fun withSwitches(vararg switches: Switch, test: () -> Unit) {
        switches.forEach { board.set(it, true) }
        try {
            test()
        } finally {
            switches.forEach { board.set(it, false) }
        }
    }

    // Acknowledgements ends the Support list, and What's New, with the same icon, opens a list of its own.
    private val settings = node(
        "settings", "view", "accessibilityId" to wire("settings-phone"),
        children = listOf(
            node("support list", children = listOf(
                settingsRow("Support", "ic_mana_circle_question"),
                settingsRow("Acknowledgements", "ic_mana_circle_information")
            )),
            node("whats new list", children = listOf(settingsRow("What's New", "ic_mana_circle_information")))
        )
    )

    /** Whether each of the settings rows [names] still shows. */
    private fun shown(vararg names: String) = visible(settings).let { shown -> names.map { it in shown } }

    @Test
    fun `hides Acknowledgements and keeps What's New`() = withSwitches(acknowledgements) {
        assertEquals(listOf(false, true), shown("Acknowledgements", "What's New"))
    }

    @Test
    fun `hides What's New and keeps Acknowledgements`() = withSwitches(whatsNew) {
        assertEquals(listOf(true, false), shown("Acknowledgements", "What's New"))
    }

    @Test
    fun `still finds Acknowledgements once Support is hidden`() = withSwitches(support, acknowledgements) {
        assertEquals(listOf(false, false, true), shown("Support", "Acknowledgements", "What's New"))
    }

    @Test
    fun `hides a message action that is a row and keeps the others`() = withSwitches(bookmark) {
        val sheet = node("sheet", children = listOf(
            node("bookmark", "view", "accessibilityId" to wire("message.actions.bookmark_save"), button),
            node("forward", "view", "accessibilityId" to wire("message.actions.forward"), button)
        ))
        assertEquals(setOf("sheet", "forward"), visible(sheet))
    }

    // A list without rows would count as one whose rows are all hidden, and go with them.
    @Test
    fun `keeps the menu when a message action is not a row`() = withSwitches(bookmark) {
        val sheet = node("sheet", children = listOf(
            node("bookmark", "view", "accessibilityId" to wire("message.actions.bookmark_save")),
            node("forward", "view", "accessibilityId" to wire("message.actions.forward"))
        ))
        assertEquals(setOf("sheet", "bookmark", "forward"), visible(sheet))
    }

    // The + button holds its long-press menu, and with it every item's icon, but none as its own child.
    @Test
    fun `hides upload items in the upload bar and the long-press menu and keeps the + button`() = withSwitches(poll, thread) {
        val composer = node("composer", children = listOf(
            node("bar", children = listOf(
                uploadItem("bar files", "ic_mana_attachment"),
                uploadItem("bar poll", "ic_mana_polls"),
                uploadItem("bar thread", "ic_mana_thread_plus")
            )),
            node("+", "view", presses, children = listOf(
                node("long-press menu", children = listOf(
                    uploadItem("menu files", "ic_mana_attachment"),
                    uploadItem("menu poll", "ic_mana_polls"),
                    uploadItem("menu thread", "ic_mana_thread")
                ))
            ))
        ))
        val shown = visible(composer)
        assertEquals(
            setOf("composer", "bar", "bar files", "+", "long-press menu", "menu files"),
            shown.filterNot { it.endsWith(" icon") }.toSet()
        )
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var support: Switch
        private lateinit var acknowledgements: Switch
        private lateinit var whatsNew: Switch
        private lateinit var bookmark: Switch
        private lateinit var poll: Switch
        private lateinit var thread: Switch

        private fun switch(key: String) = board.add(key, "Test", key, "", default = false, Applies.AT_ONCE)

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            support = switch("hideSupportRow").also(::hideSupportRow)
            acknowledgements = switch("hideAcknowledgementsRow").also(::hideAcknowledgementsRow)
            whatsNew = switch("hideWhatsNewRow").also(::hideWhatsNewRow)
            bookmark = switch("hideBookmarkAction").also(::hideBookmarkAction)
            poll = switch("hidePollUpload").also(::hidePollUpload)
            thread = switch("hideThreadUpload").also(::hideThreadUpload)
        }
    }
}
