// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Servers")

package app.bliola.extension.discord.servers

import android.util.Log
import app.bliola.extension.discord.chat.IMAGE
import app.bliola.extension.discord.chat.OpenServer
import app.bliola.extension.discord.chat.ServerItem
import app.bliola.extension.discord.chat.TEXT
import app.bliola.extension.discord.chat.objects
import app.bliola.extension.discord.layout.ROW
import app.bliola.extension.discord.layout.icon
import app.bliola.extension.discord.layout.iconUri
import app.bliola.extension.discord.layout.innerRow
import app.bliola.extension.discord.layout.lastRow
import app.bliola.extension.discord.privacy.readStateIsLocal
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.GuildCreate
import app.reseam.discord.phoenix.gateway.GuildDelete
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.rest.AcknowledgeGuild
import app.reseam.discord.phoenix.rest.Rest
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.text
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

private const val MARK_AS_READ = "mark-as-read"
private const val MARK_ALL = "bliola.mark-all-servers-read"
private const val MARK_ALL_LABEL = "Mark All Servers As Read"

// Each Mark As Read may send Discord an ack, so a long rail is acked at a steady pace, not in one burst.
private const val ACK_SPACING_MS = 500L
private const val ACK_TIMEOUT_SECONDS = 30L

// The menu a long press on a server in the rail opens. Discord may leave out its Mark As Read, or show it disabled,
// for a server with nothing unread, but always shows More Options, its last row.
private val RAIL = view { kind("list"); contains(ServerItem.match) }
private val RAIL_MENU = view { kind("popover"); contains(icon("ic_mana_settings")); contains(view { accessibilityIdStartingWith("menu-row") }) }
internal val RAIL_MORE_OPTIONS = view { matching(ROW); child(icon("ic_mana_settings")); within(RAIL_MENU) }

private val acks by lazy {
    Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "bliola-mark-all-read").apply { isDaemon = true } }
}

// Discord draws only the servers near the visible part of the rail. Those run its own Mark As Read, the action its
// screen reader menu offers. Its server marks each of the others and sends acks back, which take their dots away. All
// of them are asked for, as Ready can leave out read states Phoenix already has. One pass runs at a time, and stops
// once the switch is off or Discord refuses, as it does after too many requests.
fun markAllServersRead(switch: Switch) {
    val servers = ConcurrentHashMap.newKeySet<String>()
    fun joined(server: JSONObject?) = (server?.opt("id") as? String)?.let(servers::add)
    // Outside the gate, so the servers are known when the switch turns on mid-session.
    Gateway.edit(Ready) { ready ->
        servers.clear()
        ready.json.optJSONArray("guilds").objects().forEach(::joined)
    }
    Gateway.edit(GuildCreate) { joined(it.json) }
    Gateway.edit(GuildDelete) { servers -= it.json.optString("id") }
    switch.gated { addMarkAll(switch, servers) }
}

private fun addMarkAll(switch: Switch, servers: Set<String>) {
    val marking = AtomicBoolean()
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
        if (marking.compareAndSet(false, true)) {
            val drawn = Views.all(view { offers(MARK_AS_READ); within(RAIL) })
            val others = if (readStateIsLocal) emptySet() else servers - drawn.mapNotNull(ServerItem::keyOf).toSet()
            val marks = drawn.map { { Views.perform(it, MARK_AS_READ) } } +
                others.map { { Rest.send(AcknowledgeGuild, it).get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS) } }
            // Submitted, not executed, so a throw ends in the pass's future instead of ending the app.
            acks.submit {
                try {
                    for ((index, mark) in marks.withIndex()) {
                        if (index > 0) Thread.sleep(ACK_SPACING_MS)
                        if (!switch.enabled) break
                        mark()
                    }
                } catch (refused: Exception) {
                    Log.w("Bliola", "cannot mark every server as read", refused)
                } finally {
                    marking.set(false)
                }
            }
        }
        Views.all(RAIL_MENU).forEach { Views.send(it, "dismiss") }
        false
    }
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
