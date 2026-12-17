// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.reseam.discord.phoenix.ui.KeyedIds
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.ViewMatch
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.hidden
import app.reseam.discord.phoenix.ui.opacity
import app.reseam.discord.phoenix.ui.view
import java.util.concurrent.ConcurrentHashMap

// Discord's components, keyed by what they show.
internal val MessageTimestamp = KeyedIds("message.timestamp:")
internal val SearchResult = KeyedIds("search.result:")
private val AlertAction = KeyedIds("alert-action:")

internal val TEXT = view { kind("text") }
internal val MESSAGE_ROW = view { accessibilityId("message-row") }

// The first action of an alert is its primary one.
internal val ALERT = view { kind("modal"); contains(AlertAction.match) }

internal val CONFIRMATION = view { matching(ALERT); contains(view { accessibilityId("alert-message-preview") }) }

/**
 * Presses the primary action of the alerts [match] finds and [take] wants, once [ready] matches inside them.
 * Every view of an accepted alert is concealed, since they draw apart from the modal; while waiting for [ready]
 * they only turn transparent, since a hidden container never lays out its children.
 */
internal fun acceptAlerts(match: ViewMatch, ready: ViewMatch? = null, take: () -> Boolean = { true }) {
    val accepted = ConcurrentHashMap.newKeySet<Int>()
    val pressed = ConcurrentHashMap.newKeySet<Int>()
    fun View.accept() {
        if (pressed.add(id)) find(AlertAction.match)?.let { Views.emit(it, "press") }
    }
    fun View.conceal() {
        if (ready == null) hidden = true else opacity = 0f
    }
    Views.edit(match) {
        if (id !in accepted) {
            if (!take()) return@edit
            accepted += id
            if (ready == null) accept()
        }
        conceal()
    }
    Views.edit(view { within(match) }) { if (ancestors.any { it.id in accepted }) conceal() }
    if (ready != null) Views.edit(view { matching(ready); within(match) }) { ancestors.firstOrNull { it.id in accepted }?.accept() }
}
