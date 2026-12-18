// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.layout.ROW
import app.bliola.extension.discord.layout.SEPARATOR
import app.bliola.extension.discord.layout.iconUri
import app.bliola.extension.discord.layout.innerRow
import app.bliola.extension.discord.layout.lastRow
import app.reseam.discord.phoenix.ui.Copy
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.copy
import app.reseam.discord.phoenix.ui.hidden
import app.reseam.discord.phoenix.ui.radiusTopLeft
import app.reseam.discord.phoenix.ui.radiusTopRight
import app.reseam.discord.phoenix.ui.text
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view

// A long press opens its menu at once, so one that opens later was asked for by something else.
private const val MENU_DELAY_NS = 3_000_000_000L

// A message without text has no Copy Text, but still a Copy Message Link beside where it would be.
private val SOURCE_IDS = setOf("message.actions.copy_text", "message.actions.copy_link")
private val SOURCE = view { matching(ROW); has({ it.accessibilityId in SOURCE_IDS }, true) }
private val GROUP = view { child(SOURCE) }
private val GROUPS = view { child(GROUP) }
private val MENU = view { kind("sheet"); contains(SOURCE) }
private val IMAGE = view { kind("image") }

/** A row for the message menu, left out for a message [label] gives null for. A press closes the menu after [press]. */
internal class MenuRow(val id: String, val icon: String, val label: (message: String) -> String?, val press: (message: String) -> Unit)

/**
 * Adds [rows] to the message menu, in a group of their own after Discord's. Call it inside a feature's `switch.gated`.
 * A chat row that shows media alone gets none, since the same media may be another message's, in another chat.
 */
internal fun addToMessageMenu(rows: List<MenuRow>) {
    val opened = OpenedMenu()
    // The menu itself does not say whose it is, so the long press that opens it does. A long press on anything
    // else, such as a channel, makes that no message.
    Views.on(view { on("rowLongPress") }, "rowLongPress") { list, row ->
        opened.longPressed(ChatRows.certainMessageAt(list, row))
        true
    }
    Views.on(view { on("longPress") }, "longPress") { pressed, _ ->
        opened.longPressed(pressed.ancestors.firstOrNull { it.accessibilityId == "message-row" }?.let(ChatRows::carriedId))
        true
    }
    Views.append(GROUPS) { groups ->
        opened.messageOf(groups)?.let { message -> group(groups, rows.mapNotNull { row -> row.label(message)?.let { row to it } }) }
    }
    rows.forEach { row ->
        Views.on(view { accessibilityId(row.id) }, "press") { pressed, _ ->
            opened.messageOf(pressed)?.let(row.press)
            Views.all(MENU).forEach { Views.send(it, "dismiss") }
            Views.refresh()
            false
        }
    }
}

/** Which message the open menu is about. It is used on the guest's thread alone. */
private class OpenedMenu {
    private var message: String? = null
    private var pressedAt = 0L
    private var menu: Int? = null

    fun longPressed(message: String?) {
        this.message = message
        pressedAt = System.nanoTime()
        menu = null
    }

    /** The message whose menu [view] is in, or null for a menu that no long press on a message opened. */
    fun messageOf(view: View): String? {
        val shown = view.ancestors.firstOrNull { it.kind == "sheet" }?.id ?: return null
        if (menu == null && System.nanoTime() - pressedAt < MENU_DELAY_NS) menu = shown
        return message.takeIf { menu == shown }
    }
}

// Copies of the group and row of Copy Text, which show even when Hide message menu items hides what they copy.
private fun group(groups: View, rows: List<Pair<MenuRow, String>>): Copy? {
    if (rows.isEmpty()) return null
    val group = groups.find(GROUP) ?: return null
    val source = group.find(SOURCE) ?: return null
    val separator = group.find(view { matching(SEPARATOR); follows(ROW) })
    // The group's first row has its top corners, and in a group without separators the border that separates it.
    val first = group.find(ROW) ?: return null
    val children = rows.flatMapIndexed { index, (row, label) ->
        val copied = copy(source) {
            edit(source) {
                hidden = false
                accessibilityId = row.id
                accessibilityLabel = label
                if (index == rows.lastIndex) lastRow() else innerRow(first)
                radiusTopLeft = if (index == 0) first.radiusTopLeft else 0f
                radiusTopRight = if (index == 0) first.radiusTopRight else 0f
            }
            edit(IMAGE) { uri = iconUri(row.icon) }
            edit(TEXT) { text = label }
        }
        listOfNotNull(separator.takeIf { index > 0 }?.let { copy(it) { edit(it) { hidden = false } } }, copied)
    }
    return copy(group, children) { edit(group) { hidden = false } }
}
