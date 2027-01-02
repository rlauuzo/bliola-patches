// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("LinkDestinations")

package app.bliola.extension.discord.chat

import android.icu.text.IDNA
import app.bliola.extension.discord.layout.EMOJI_OR_STICKER
import app.bliola.extension.discord.phoenix.Redraws
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.ui.ViewProps
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.color
import app.reseam.discord.phoenix.ui.paragraphs
import app.reseam.discord.phoenix.ui.spans

private const val MAX_MESSAGES = 1000

// The end of a masked link's label, its address and the address's authority.
private val ADDRESS = Regex("""]\(\s*<?(https?://([^\s/?#]*))""", RegexOption.IGNORE_CASE)
private val CUSTOM_EMOJI = Regex("<a?:\\w+:\\d+>")
private val NOT_ASCII = Regex("[^ -~]")
private val SPOILER_MARK = Regex("\\|\\|")

// Markdown's own characters, and what Phoenix draws in place of a custom emoji or around a name.
private const val UNCOMPARED = "*_~|`\\\uFFFC\u2060\u2068\u2069\uFE0F"

// What Phoenix may draw as something else: an address, a :name: emoji, and all but plain text, such as the < of a
// timestamp or mention. The characters listed last count as plain text but can be part of an emoji.
private val REDRAWN = Regex(
    "://|:[\\w+\\-]+:|[^\\p{L}\\p{M}\\p{N}\\p{P}\\p{Sc}\\p{Zs}\\s+=>^`|~]|[\\uFE0F\\u20E3\\u2139\\u203C\\u2049\\u3030\\u303D]"
)

/** A masked link's [site], or null for an emoji or sticker, and the message's text from the link before it to its label. */
internal class MaskedLink(val before: String, val site: String?, val inSpoiler: Boolean)

/**
 * Names the site after each masked link. A drawn link carries only its place among what a message lets you press, so its
 * site comes from the message's own text, by its label.
 */
fun showLinkDestinations(switch: Switch) = switch.gated {
    val messages = Recent<String, List<MaskedLink>>(MAX_MESSAGES)
    readMessages(switch) { message ->
        // An update may carry only what changed.
        val content = message.json.opt("content") as? String ?: return@readMessages
        if (messages.update(message.id) { old -> maskedLinks(content).takeIf { it.isNotEmpty() || old != null } }) {
            Redraws.request(listOf(MESSAGE_TEXT))
        }
    }
    Views.edit(MESSAGE_TEXT) { message ->
        val links = messages[message]?.takeIf { it.isNotEmpty() } ?: return@edit
        val drawn = spans ?: return@edit
        val sites = sitesAfter(drawn, links).ifEmpty { return@edit }
        val ranges = paragraphs
        var end = 0
        spans = drawn.flatMap { span ->
            end += span.text.orEmpty().length
            val site = sites[span] ?: return@flatMap listOf(span)
            val added = listOf(textSpan(" ", null), siteTag(site, color))
            val length = added.sumOf { it.text.orEmpty().length }
            ranges?.forEach { range ->
                range.start?.let { if (it >= end) range.start = it + length }
                range.end?.let { if (it >= end) range.end = it + length }
            }
            end += length
            listOf(span) + added
        }
        paragraphs = ranges
    }
}

/**
 * The masked links in a message's [content], and those in its code, which Discord does not draw as links. There are none
 * if one of them may be drawn with another label than it is written with, since that can be the label of another link.
 */
internal fun maskedLinks(content: String): List<MaskedLink> {
    val spoilerMarks = SPOILER_MARK.findAll(content).map { it.range.first }.toList()
    val addresses = ADDRESS.findAll(content).toList()
    // Phoenix may read an address that ADDRESS doesn't.
    if (addresses.size != content.split("](").size - 1) return emptyList()
    var last = 0
    return addresses.map { link ->
        val before = content.substring(last, link.range.first)
        // The label starts at this bracket or a later one.
        if (REDRAWN.containsMatchIn(before.substringAfter('[').replace(CUSTOM_EMOJI, ""))) return emptyList()
        val address = link.groups[1]!!.range
        val site = if (EMOJI_OR_STICKER.containsMatchIn(content.substring(address.first))) null else site(link.groupValues[2])
        val opened = spoilerMarks.count { it < link.range.first }
        val inSpoiler = opened % 2 == 1 && opened < spoilerMarks.size
        MaskedLink(comparable(before), site, inSpoiler).also { last = address.last + 1 }
    }
}

// Lookalike letters show in the coded form browsers use. A bracket or backslash can hide the site from this but not
// from the browser, so such an address shows as written.
private fun site(authority: String): String? {
    val address = authority.substringBefore(')')
    val shown = if (address.any { it in "(\\" }) authority else address.trimEnd('>').substringAfterLast('@')
    // As browsers do, this keeps ß apart from ss, which java.net.IDN does not.
    val coded = IDNA.getUTS46Instance(IDNA.NONTRANSITIONAL_TO_ASCII).nameToASCII(shown, StringBuilder(), IDNA.Info())
    return coded.replace(NOT_ASCII, "?").ifEmpty { null }
}

/**
 * What to name after each span that ends a masked link. Links that share a label each name every site they may open.
 * Their order can't tell them apart, since a link in code is not drawn and a mention may read the same. A label that is
 * also in a spoiler names nothing, so the tag gives nothing in the spoiler away.
 */
private fun sitesAfter(drawn: List<ViewProps.Span>, links: List<MaskedLink>): Map<ViewProps.Span, String> = buildMap {
    for (parts in drawn.filter { it.link != null }.groupBy { it.link }.values) {
        val label = comparable(parts.joinToString("") { it.text.orEmpty() })
        val named = links.filter { it.before.endsWith("[$label") }
        val sites = named.mapNotNull { it.site }.distinct()
        if (label.isNotEmpty() && sites.isNotEmpty() && named.none { it.inSpoiler }) put(parts.last(), sites.joinToString())
    }
}

private fun comparable(text: String) = text.replace(CUSTOM_EMOJI, "").filterNot { it.isWhitespace() || it in UNCOMPARED }

// Discord draws a background from the first letter to the last, so the tag brings its own space at each side.
private fun siteTag(site: String, textColor: Long?) = textSpan("\u00A0$site\u00A0", textColor?.faded(0xD9)).apply {
    scale = 13.0 / 16
    bg = textColor?.faded(0x29)?.toDouble()
    bgRadius = 5.0
    bgInsetY = 2.0
}

private fun Long.faded(alpha: Long) = (this and 0xFFFFFF) or (alpha shl 24)
