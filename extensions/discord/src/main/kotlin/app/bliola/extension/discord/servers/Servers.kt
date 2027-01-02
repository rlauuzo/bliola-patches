// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Servers")

package app.bliola.extension.discord.servers

import app.bliola.extension.discord.chat.IMAGE
import app.bliola.extension.discord.chat.OpenServer
import app.bliola.extension.discord.chat.TEXT
import app.bliola.extension.discord.layout.ROW
import app.bliola.extension.discord.layout.icon
import app.bliola.extension.discord.layout.iconUri
import app.bliola.extension.discord.layout.innerRow
import app.bliola.extension.discord.layout.lastRow
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.record
import app.reseam.discord.phoenix.ui.text
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import java.util.concurrent.Executors

private const val MARK_AS_READ = "mark-as-read"
private const val MARK_ALL = "bliola.mark-all-servers-read"
private const val MARK_ALL_LABEL = "Mark All Servers As Read"

// Discord mostly draws the rows it had left out within one round, but may take longer on a busy phone.
private const val ROUND_MS = 100L
private const val EMPTY_ROUNDS = 5

// The menu a long press on a server in the rail opens. Discord may leave out its Mark As Read, or show it disabled,
// for a server with nothing unread, but always shows More Options, its last row.
private val RAIL = view { kind("list"); contains(view { offers(MARK_AS_READ) }) }
private val RAIL_MENU = view { kind("popover"); contains(icon("ic_mana_settings")); contains(view { accessibilityIdStartingWith("menu-row") }) }
internal val RAIL_MORE_OPTIONS = view { matching(ROW); child(icon("ic_mana_settings")); within(RAIL_MENU) }

private val passes by lazy {
    Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "bliola-mark-all-read").apply { isDaemon = true } }
}

// Every server and folder in the rail runs Discord's own Mark As Read, the action its screen reader menu offers.
// Discord sends what is marked together in shared requests, so marking every row at once is no burst of requests. The
// pass looks at the rail anew until [EMPTY_ROUNDS] in a row find no new row, as Discord takes rows away again when the
// user scrolls.
fun markAllServersRead(switch: Switch) = switch.gated {
    Views.clone(RAIL_MORE_OPTIONS) { row ->
        edit(row) {
            accessibilityId = MARK_ALL
            accessibilityLabel = MARK_ALL_LABEL
            lastRow()
        }
        edit(IMAGE) { uri = iconUri("ic_mana_double_checkmark") }
        edit(TEXT) { text = MARK_ALL_LABEL }
    }
    // More Options is no longer the last row.
    Views.edit(RAIL_MORE_OPTIONS) { previous?.let { innerRow(it) } }
    Views.on(view { accessibilityId(MARK_ALL) }, "press") { _, _ ->
        // Submitted, not executed, so a throw ends in the pass's future instead of ending the app.
        passes.submit {
            val marked = mutableSetOf<Any>()
            var empty = 0
            while (empty < EMPTY_ROUNDS) {
                drawWholeRail()
                Thread.sleep(ROUND_MS)
                val items = Views.all(view { offers(MARK_AS_READ); within(RAIL) }).filter { marked.add(it.accessibilityId ?: it.id) }
                items.forEach { Views.perform(it, MARK_AS_READ) }
                if (items.isEmpty()) empty++ else empty = 0
            }
        }
        Views.all(RAIL_MENU).forEach { Views.send(it, "dismiss") }
        false
    }
}

/** Discord draws only the rows near the range that Android reports as visible, so this reports all of them. */
private fun drawWholeRail() = Views.all(RAIL).forEach { rail ->
    val count = rail.props["count"] ?: return@forEach
    val epoch = rail.props["epoch"] ?: wire(0)
    Views.send(rail, "range", record("start" to wire(0), "end" to count, "epoch" to epoch, "scrolling" to wire(false)))
}

fun serverDetails(switch: Switch) {
    OpenServer.follow()
    // A new session may be another account's, with other servers and memberships.
    Gateway.edit(Ready) {
        GuildData.clear()
        ServerDetails.clear()
    }
    switch.gated(ServerDetails::register)
}
