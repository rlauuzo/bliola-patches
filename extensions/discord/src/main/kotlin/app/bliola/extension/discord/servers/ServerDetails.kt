// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.servers

import android.util.Log
import app.bliola.extension.discord.chat.OpenServer
import app.bliola.extension.discord.chat.ServerItem
import app.bliola.extension.discord.chat.TEXT
import app.reseam.discord.phoenix.snowflakeTime
import app.reseam.discord.phoenix.ui.Copy
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.copy
import app.reseam.discord.phoenix.ui.hidden
import app.reseam.discord.phoenix.ui.role
import app.reseam.discord.phoenix.ui.text
import app.reseam.discord.phoenix.ui.view
import java.text.DateFormat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

// A server's sheet: its action tabs, then groups of rows, one of them holding switches. A row holds an optional
// icon, a column of a title and an optional subtitle, then what trails it, such as a switch.
private val SWITCH_ROW = view { has(View::role, "switch") }
private val ROW_TITLE = view { matching(TEXT); first() }
private val ROW_SUBTITLE = view { matching(TEXT); follows(TEXT) }
private val ROW_TRAILING = view { last(); follows(view { child(TEXT) }) }
private val SWITCH_GROUP = view { child(SWITCH_ROW) }
private val SUBTITLED_SWITCH = view { matching(SWITCH_ROW); contains(ROW_SUBTITLE) }
private val SEPARATOR = view { follows(SWITCH_ROW) }
private val SERVER_SHEET = view { kind("sheet"); contains(view { accessibilityId("tab-notifications") }) }
private val SHEET_GROUPS = view { child(SWITCH_GROUP); within(SERVER_SHEET) }
private val VERIFICATION_LEVELS = listOf("None", "Low", "Medium", "High", "Highest")

/** A group of details after the server sheet's own, its rows copied from Discord's subtitled switch rows. */
internal object ServerDetails {
    @Volatile
    private var opening: String? = null
    private val sheets = ConcurrentHashMap<Int, String>()
    private val details = ConcurrentHashMap<String, List<Pair<String, String>>>()
    private val loading = ConcurrentHashMap.newKeySet<String>()

    /** Call inside the feature's gate. */
    fun register() {
        // From the rail's menu the sheet is that server's, from anywhere else the open server's.
        Views.on(RAIL_MORE_OPTIONS, "press") { row, _ ->
            opening = ServerItem.keyAround(row)
            true
        }
        Views.append(SHEET_GROUPS) { groups -> serverOf(groups)?.let(::detailsOf)?.let { group(groups, it) } }
    }

    private fun serverOf(groups: View): String? =
        sheets[groups.id] ?: (opening.also { opening = null } ?: OpenServer.id)?.also { sheets[groups.id] = it }

    // Null until the details are in, which redraws the sheet.
    private fun detailsOf(server: String) = details[server] ?: null.also { load(server) }

    private fun load(server: String) {
        if (!loading.add(server)) return
        GuildData.guild(server)
            .thenCombine(GuildData.ownMember(server)) { guild, member -> detailRows(server, guild.json, member.json) }
            .whenComplete { rows, error ->
                if (rows != null) {
                    details[server] = rows
                    Views.refresh()
                } else {
                    loading.remove(server)
                    Log.w("Bliola", "server details: cannot load $server", error)
                }
            }
    }

    private fun group(groups: View, rows: List<Pair<String, String>>): Copy? {
        val group = groups.find(SWITCH_GROUP) ?: return null
        val row = group.find(SUBTITLED_SWITCH) ?: return null
        val separator = group.find(SEPARATOR)
        return copy(
            group,
            rows.flatMapIndexed { index, (label, value) ->
                listOfNotNull(
                    separator?.takeIf { index > 0 }?.let { copy(it) },
                    copy(row) {
                        edit(row) {
                            accessibilityLabel = "$label, $value"
                            role = "text"
                        }
                        edit(ROW_TITLE) { text = label }
                        edit(ROW_SUBTITLE) { text = value }
                        edit(ROW_TRAILING) { hidden = true }
                    }
                )
            }
        )
    }
}

/** The labeled details of [server] from its [guild] object and the user's own [member] object, each field optional. */
internal fun detailRows(server: String, guild: JSONObject, member: JSONObject): List<Pair<String, String>> {
    val count = NumberFormat.getIntegerInstance()
    return listOfNotNull(
        "Created" to date(snowflakeTime(server)),
        (member.opt("joined_at") as? String)?.let(::isoTime)?.let { "Joined" to date(it) },
        (guild.opt("approximate_member_count") as? Number)?.let { "Members" to count.format(it.toLong()) },
        guild.optJSONArray("roles")?.let { "Roles" to count.format(it.length().toLong()) },
        (guild.opt("premium_subscription_count") as? Number)?.let { "Boosts" to "${count.format(it.toLong())} (level ${guild.optInt("premium_tier")})" },
        (guild.opt("verification_level") as? Number)?.let { VERIFICATION_LEVELS.getOrNull(it.toInt()) }?.let { "Verification" to it }
    )
}

private fun date(millis: Long) = DateFormat.getDateInstance(DateFormat.LONG).format(Date(millis))

// Discord's times carry microseconds, which SimpleDateFormat would read as milliseconds.
private fun isoTime(time: String): Long? = runCatching {
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).parse(time.replace(Regex("""\.\d+"""), ""))?.time
}.getOrNull()
