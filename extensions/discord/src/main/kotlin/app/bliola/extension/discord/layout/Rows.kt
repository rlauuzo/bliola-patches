// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.layout

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.ViewMatch
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.borderColor
import app.reseam.discord.phoenix.ui.borderSides
import app.reseam.discord.phoenix.ui.borderWidth
import app.reseam.discord.phoenix.ui.hidden
import app.reseam.discord.phoenix.ui.radius
import app.reseam.discord.phoenix.ui.radiusBottomLeft
import app.reseam.discord.phoenix.ui.radiusBottomRight
import app.reseam.discord.phoenix.ui.radiusTopLeft
import app.reseam.discord.phoenix.ui.radiusTopRight
import app.reseam.discord.phoenix.ui.role
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view

// Discord's grouped lists, in settings, sheets and menus. A row has a role, and rows are separated by a view
// between them or by their bottom border.
internal val ROW = view { has(View::role, "button") }

internal val SEPARATOR = view { has(View::role, null) }

internal fun iconUri(name: String) = "res://$name"

internal fun icon(name: String) = view { has(View::uri, iconUri(name)) }

/** A row of Discord's settings, by the [icon] it shows, since its id is its translated label. */
internal fun settingsRow(icon: ViewMatch) = view { matching(ROW); within(view { accessibilityId("settings-phone") }); contains(icon) }

private val hiddenRows = mutableListOf<Pair<ViewMatch, Switch?>>()

/** Whether this list hides every row from [first] on. */
private fun View.hidesRowsFrom(first: View?): Boolean {
    val hidden = hiddenRows.filter { (_, switch) -> switch == null || switch.enabled }.flatMap { findAll(it.first) }.mapTo(HashSet()) { it.id }
    return generateSequence(first) { it.next }.filter { it.role == "button" || it.role == "switch" }.all { it.id in hidden }
}

/**
 * Hides a [row] with the separator after it, gated by [switch] when given. The separator before it goes once
 * every row after it is hidden, and a list left without rows goes with its header.
 */
internal fun hideRow(row: ViewMatch, switch: Switch? = null) {
    hiddenRows += row to switch
    val register = {
        val list = view { child(row) }
        Views.hide(row)
        Views.hide(view { matching(SEPARATOR); follows(row) })
        Views.edit(view { matching(SEPARATOR); precedes(row) }) { if (parent?.hidesRowsFrom(next) == true) hidden = true }
        Views.edit(list) { if (hidesRowsFrom(children.firstOrNull())) hidden = true }
        Views.edit(view { child(view { kind("text"); precedes(list) }) }) {
            if (find(list)?.run { hidesRowsFrom(children.firstOrNull()) } == true) hidden = true
        }
    }
    if (switch != null) switch.gated(register) else register()
}

/** Styles this row as its list's last, after another: square top corners, no separator, and the list's rounded bottom corners. */
internal fun View.lastRow() {
    radiusTopLeft = 0f
    radiusTopRight = 0f
    borderWidth = 0f
    val corner = ancestors.firstNotNullOfOrNull { it.radius } ?: return
    radiusBottomLeft = corner
    radiusBottomRight = corner
}

/** Styles this row as one with another after it: [like]'s separator, and square bottom corners. */
internal fun View.innerRow(like: View) {
    borderSides = like.borderSides
    borderColor = like.borderColor
    borderWidth = like.borderWidth
    radiusBottomLeft = 0f
    radiusBottomRight = 0f
}
