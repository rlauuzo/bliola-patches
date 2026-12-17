// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Chat")

package app.bliola.extension.discord.chat

import android.os.SystemClock
import android.text.format.DateFormat as AndroidDateFormat
import android.text.format.DateUtils
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.snowflakeTime
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.field
import app.reseam.discord.phoenix.ui.selectable
import app.reseam.discord.phoenix.ui.text
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.ui.with
import app.reseam.discord.phoenix.wire
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private const val REVEAL_SPOILERS = "reveal_spoilers"

// A Delete row opens its confirmation at once, so one that opens later was asked for by something else.
private const val CONFIRMATION_DELAY_MS = 3000L

private val MESSAGE_LIST = view { kind("list"); contains(MESSAGE_ROW) }
private val DELETE = view { accessibilityId("message.actions.delete") }
private val MASKED_LINK_WARNING = view { matching(ALERT); contains(view { accessibilityId("masked-link-url") }) }
private val SEARCH_RESULT_HEADER = view { precedes(view { accessibilityId("message-row-chat-item") }) }
private val SEARCH_RESULT_TIME = SearchResult.part(view { matching(TEXT); follows(view { child(TEXT) }); within(SEARCH_RESULT_HEADER) })
private val BIO = view { matching(TEXT); has(View::selectable, false); within(view { accessibilityId("profile-tab-pages") }) }
private val STATUS = view { matching(TEXT); on("textTruncated"); within(view { accessibilityId("profile-scroll") }) }

// A message row's swipe to reply or edit is its pan worklet.
fun disableMessageSwipes(switch: Switch) = switch.gated {
    Views.edit(MESSAGE_ROW) { set("panWorklet", WireValue.Null) }
}

// A jump Phoenix animates through the message list is asked again without the animation.
fun instantChatJumps(switch: Switch) = switch.gated {
    Views.editScroll(MESSAGE_LIST) { _, request ->
        request.takeIf { it.field("animated") == wire(true) }?.with("animated", wire(false))
    }
}

// Performs Discord's own Reveal spoilers, the action its screen reader offers only on a message with spoilers.
fun revealSpoilers(switch: Switch) = switch.gated {
    val revealed = ConcurrentHashMap.newKeySet<Int>()
    Views.edit(view { offers(REVEAL_SPOILERS); within(MESSAGE_ROW) }) {
        if (revealed.add(id)) Views.perform(this, REVEAL_SPOILERS)
    }
}

fun preciseTimestamps(switch: Switch) = switch.gated {
    Views.edit(MessageTimestamp) { message ->
        text = text?.let { withSeconds(it, Clocks.at(Date(snowflakeTime(message)))) }
    }
}

fun fullSearchDates(switch: Switch) = switch.gated {
    Views.edit(SEARCH_RESULT_TIME) { message ->
        val time = Date(snowflakeTime(message))
        text = SearchDates.shown(time)
        accessibilityLabel = SearchDates.spoken(time)
    }
}

// Discord's Leaving Discord warning, answered with its primary button.
fun skipMaskedLinkWarnings(switch: Switch) = switch.gated {
    acceptAlerts(MASKED_LINK_WARNING)
}

// The confirmation's preview shows its message's timestamp a batch after the alert itself.
fun deleteWithoutConfirmation(switch: Switch) = switch.gated {
    val pressedAt = AtomicLong()
    Views.on(DELETE, "press") { _, _ ->
        pressedAt.set(SystemClock.uptimeMillis())
        true
    }
    acceptAlerts(CONFIRMATION, ready = MessageTimestamp.match) {
        val at = pressedAt.getAndSet(0L)
        at != 0L && SystemClock.uptimeMillis() - at < CONFIRMATION_DELAY_MS
    }
}

// Discord draws a profile's bio and custom status as text that can't be selected.
fun copyProfileText(switch: Switch) = switch.gated {
    Views.edit(BIO) { selectable = true }
    Views.edit(STATUS) { selectable = true }
}

/**
 * [shown] with the last of [clocks] it shows swapped for the same clock with seconds. Each clock pairs the time as
 * it shows without and with seconds. A clock right after a digit is part of a date, such as 1.05 in 11.05.2026.
 */
internal fun withSeconds(shown: String, clocks: List<Pair<String, String>>): String {
    val spaced = shown.spaced()
    for ((short, precise) in clocks) {
        val at = spaced.lastIndexOf(short.spaced())
        if (at >= 0 && shown.getOrNull(at - 1)?.isDigit() != true) return shown.replaceRange(at, at + short.length, precise)
    }
    return shown
}

// Android and Discord may put a narrow or no-break space before AM and PM.
private fun String.spaced() = replace('\u202F', ' ').replace('\u00A0', ' ')

// The phone language's 12- and 24-hour clocks, each beside the same clock with seconds. Views edit one at a time.
private object Clocks {
    private val formats = listOf("hm" to "hms", "Hm" to "Hms").map { (short, precise) -> format(short) to format(precise) }

    fun at(time: Date) = formats.map { (short, precise) -> short.format(time) to precise.format(time) }

    private fun format(skeleton: String) = Locale.getDefault().let { SimpleDateFormat(AndroidDateFormat.getBestDateTimePattern(it, skeleton), it) }
}

// A search result's time as Discord dates its chat, 12/06/2026 1:05 PM in English, or only the clock for today.
private object SearchDates {
    private val day = SimpleDateFormat(AndroidDateFormat.getBestDateTimePattern(Locale.getDefault(), "MMddyyyy"))
    private val clock = DateFormat.getTimeInstance(DateFormat.SHORT)
    private val spoken = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT)

    fun shown(time: Date) = if (DateUtils.isToday(time.time)) clock.format(time) else "${day.format(time)} ${clock.format(time)}"

    fun spoken(time: Date): String = spoken.format(time)
}
