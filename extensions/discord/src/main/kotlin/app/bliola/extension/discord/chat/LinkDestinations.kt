// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("LinkDestinations")

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.layout.EMOJI_OR_STICKER
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.ui.ViewProps
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.color
import app.reseam.discord.phoenix.ui.paragraphs
import app.reseam.discord.phoenix.ui.spans
import java.net.IDN

private const val MAX_MESSAGES = 1000

// The end of a masked link's label, its address and the address's authority.
private val ADDRESS = Regex("""]\(\s*<?(https?://([^\s/?#]*))""", RegexOption.IGNORE_CASE)
private val CUSTOM_EMOJI = Regex("<a?:\\w+:\\d+>")
private val NOT_ASCII = Regex("[^ -~]")

// Markdown's own characters, and what Phoenix draws in place of a custom emoji or around a name.
private const val UNCOMPARED = "*_~|`\\\uFFFC\u2060\u2068\u2069\uFE0F"

/** A masked link's [site], or null for an emoji or sticker, and the message's text from the link before it to its label. */
internal class MaskedLink(val before: String, val site: String?)

/**
 * Names the site after each masked link. A drawn link carries only its place among what a message lets you press, so its
 * site comes from the message's own text, by its label.
 */
fun showLinkDestinations(switch: Switch) = switch.gated {
    val messages = Recent<String, List<MaskedLink>>(MAX_MESSAGES)
    Messages.edit { message ->
        // An update may carry only what changed.
        val content = message.json.opt("content") as? String ?: return@edit
        if (messages.update(message.id) { old -> maskedLinks(content).takeIf { it.isNotEmpty() || old != null } }) Views.refresh()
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

/** The masked links in a message's [content], and those in its code, which Discord does not draw as links. */
internal fun maskedLinks(content: String): List<MaskedLink> {
    var last = 0
    return ADDRESS.findAll(content).map { link ->
        val address = link.groups[1]!!.range
        val site = if (EMOJI_OR_STICKER.containsMatchIn(content.substring(address.first))) null else site(link.groupValues[2])
        MaskedLink(comparable(content.substring(last, link.range.first)), site).also { last = address.last + 1 }
    }.toList()
}

// Lookalike letters show in the coded form browsers use. A bracket or backslash can hide the site from this but not
// from the browser, so such an address shows as written.
private fun site(authority: String): String? {
    val address = authority.substringBefore(')')
    val shown = if (address.any { it in "(\\" }) authority else address.trimEnd('>').substringAfterLast('@')
    return runCatching { IDN.toASCII(shown) }.getOrDefault(shown).lowercase().replace(NOT_ASCII, "?").ifEmpty { null }
}

/**
 * The site to name after each span that ends a masked link. Links that share a label pair up in order. Where the message
 * draws another number of them than its text holds, as when one is in code, each names every site it may open.
 */
private fun sitesAfter(drawn: List<ViewProps.Span>, links: List<MaskedLink>): Map<ViewProps.Span, String> {
    val byLabel = drawn.filter { it.link != null }.groupBy { it.link }.values
        .groupBy({ parts -> comparable(parts.joinToString("") { it.text.orEmpty() }) }, { it.last() })
    return buildMap {
        for ((label, ends) in byLabel - "") {
            val named = links.filter { it.before.endsWith("[$label") }
            val every = named.mapNotNull { it.site }.distinct().joinToString().ifEmpty { null }
            ends.forEachIndexed { index, end ->
                (if (named.size == ends.size) named[index].site else every)?.let { put(end, it) }
            }
        }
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
