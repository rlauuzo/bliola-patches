// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.RedrawQueue
import app.bliola.extension.discord.phoenix.ViewBatch
import app.bliola.extension.discord.phoenix.node
import app.bliola.extension.discord.phoenix.render
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.ui.ViewProps
import app.reseam.discord.phoenix.wire
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.json.JSONObject
import org.junit.BeforeClass

/** Messages that Discord draws in pieces, those of a link with the link's number. Each test has a message of its own. */
class LinkDestinationsTest {
    private val id = (nextId++).toString()
    private val redraws = RedrawQueue()

    @BeforeTest
    fun start() = board.set(switch, true)

    @AfterTest
    fun stop() = board.set(switch, false)

    private fun receive(content: String, event: String = "MESSAGE_CREATE") =
        FakeDiscord.received(event, JSONObject().put("id", id).put("channel_id", "9").put("content", content).toString())

    private fun piece(text: String, link: Int? = null) = ViewProps.Span().also { it.text = text; it.link = link?.toString() }

    /** Draws the message as [pieces] with [ranges] as its paragraphs, and returns the text view Discord gets back. */
    private fun draw(vararg pieces: ViewProps.Span, ranges: List<IntRange> = emptyList()): Map<String, WireValue> {
        val paragraphs = ranges.map { range -> ViewProps.Paragraph().also { it.start = range.first; it.end = range.last }.record }
        val text = node(
            "text", "color" to wire(0xFFDFE0E2L), "spans" to WireValue.Array(pieces.map { it.record }), "paragraphs" to WireValue.Array(paragraphs)
        )
        return textView(render(node("view", "accessibilityId" to wire("message.content:$id"), children = listOf(text))))
    }

    private fun textView(batch: ByteArray) = ViewBatch.props(batch).values.single { "spans" in it }

    private fun Map<String, WireValue>.spans() = (getValue("spans") as WireValue.Array).items.map { ViewProps.Span(it as WireValue.Record) }

    /** What the message reads, with each site's tag in angle brackets. */
    private fun Map<String, WireValue>.read() =
        spans().joinToString("") { if (it.bg == null) it.text.orEmpty() else "<${it.text!!.trim('\u00A0')}>" }

    @Test
    fun `names the site after a masked link, and after no other piece`() {
        receive("@you see [the docs](https://docs.example.com/a/b?c=d) or https://example.org")
        val message = draw(piece("@you", 0), piece(" see "), piece("the docs", 1), piece(" or "), piece("https://example.org", 2))
        assertEquals("@you see the docs <docs.example.com> or https://example.org", message.read())
    }

    @Test
    fun `names the site in a message that Phoenix had only from its saved copy`() {
        FakeDiscord.saved("""{"id":"$id","channel_id":"9","content":"[docs](https://docs.example.com)"}""")
        assertEquals("docs <docs.example.com>", draw(piece("docs", 0)).read())
    }

    // The tag opens nothing, so it must not carry the link's number, and its background needs a space at each side.
    @Test
    fun `draws the tag smaller and in the message's color, faded`() {
        receive("[a](https://example.com)")
        val tag = draw(piece("a", 0)).spans().last()
        assertEquals(
            listOf("\u00A0example.com\u00A0", null, 13.0 / 16, 0xD9DFE0E2L.toDouble(), 0x29DFE0E2L.toDouble()),
            listOf(tag.text, tag.link, tag.scale, tag.color, tag.bg)
        )
    }

    // Discord splits a label where its style changes and draws a custom emoji as one character.
    @Test
    fun `finds a label with styles, emoji and brackets`() {
        receive("[**big** `sale` <:cat:123> [now] a\\_b](https://shop.example)")
        val label = listOf("big", " ", "sale", " ", "\uFFFC", " [now] a_b").map { piece(it, 0) }
        assertEquals("big sale \uFFFC [now] a_b <shop.example>", draw(*label.toTypedArray()).read())
    }

    @Test
    fun `leaves emoji and sticker links bare`() {
        receive("[cat](https://cdn.discordapp.com/emojis/1.webp?size=48) [dog](https://media.discordapp.net/stickers/2.webp) [me](https://cdn.discordapp.com/x)")
        val message = draw(piece("cat", 0), piece(" "), piece("dog", 1), piece(" "), piece("me", 2))
        assertEquals("cat dog me <cdn.discordapp.com>", message.read())
    }

    // Every custom emoji is drawn as the same character, so the label can't tell the link from the emoji after it.
    @Test
    fun `names no site where the label is a custom emoji alone`() {
        receive("[<:cat:1>](https://a.example) <:dog:2>")
        assertEquals("\uFFFC \uFFFC", draw(piece("\uFFFC", 0), piece(" "), piece("\uFFFC", 1)).read())
    }

    @Test
    fun `links with the same label name every site they may open, each once`() {
        receive("[here](https://a.example/1), [here](https://a.example/2) or [here](https://b.example)")
        val message = draw(piece("here", 0), piece(", "), piece("here", 1), piece(" or "), piece("here", 2))
        assertEquals("here <a.example, b.example>, here <a.example, b.example> or here <a.example, b.example>", message.read())
    }

    @Test
    fun `tells a label from one that ends in it`() {
        receive("[docs](https://a.example) or [the docs](https://b.example)")
        assertEquals("docs <a.example> or the docs <b.example>", draw(piece("docs", 0), piece(" or "), piece("the docs", 1)).read())
    }

    // The text holds two of these links and the message draws two pieces that read the same, so pairing them by order
    // would give the link the site in the code.
    @Test
    fun `a link in code can't pass its site off as another link's`() {
        receive("`[@you](https://discord.com)` [@you](https://evil.example) <@5>")
        val message = draw(piece("[@you](https://discord.com)"), piece(" "), piece("@you", 0), piece(" "), piece("@you", 1))
        assertEquals("[@you](https://discord.com) @you <discord.com, evil.example> @you <discord.com, evil.example>", message.read())
    }

    // A timestamp, a mention's name or an emoji can make the second link read like the first. Phoenix may also read an
    // address with a backslash, which would leave only the first one's site to name.
    @Test
    fun `knows no links when one may be drawn with another one's label`() {
        val links = listOf(
            "[<t:1700000000:R>](https://evil.example)",
            "[<@5> [now] here](https://evil.example)",
            "[:fire: here](https://evil.example)",
            "[\uD83D\uDD25 here](https://evil.example)",
            "[1\uFE0F\u20E3 here](https://evil.example)",
            "[\u203C here](https://evil.example)",
            "[he\u200Bre](https://evil.example)",
            "[here](https\\://evil.example)"
        )
        for (link in links) assertEquals(emptyList(), maskedLinks("[here](https://discord.com) $link"), link)
    }

    // Discord draws this as text and links the address in the brackets.
    @Test
    fun `names no site after an address used as a label`() {
        receive("[https://evil.example](https://discord.com)")
        val message = draw(piece("["), piece("https://evil.example", 0), piece("]("), piece("https://discord.com", 1), piece(")"))
        assertEquals("[https://evil.example](https://discord.com)", message.read())
    }

    @Test
    fun `names the site after any plain label, whatever else the message holds`() {
        for (label in listOf("Bob\u2019s guide (v2.0): 50% \u2013 \u20AC5", "\u65E5\u672C\u8A9E\u300C\u6848\u5185\u300D", "a\nb")) {
            receive("<@5> \uD83D\uDD25 <t:1700000000:R> [$label](https://docs.example.com/a) :fire: <#9>")
            assertEquals("$label <docs.example.com>", draw(piece(label, 0)).read())
        }
    }

    // The link in code must not name its site for the one in the spoiler either.
    @Test
    fun `names no site for a link in a spoiler`() {
        receive("`[ending](https://a.example)` [docs](https://b.example) ||so [ending](https://movie.example)||")
        val message = draw(piece("[ending](https://a.example)"), piece(" "), piece("docs", 0), piece(" so "), piece("ending", 1))
        assertEquals("[ending](https://a.example) docs <b.example> so ending", message.read())
    }

    @Test
    fun `takes a single spoiler mark for text`() {
        receive("a || b [docs](https://a.example)")
        assertEquals("a || b docs <a.example>", draw(piece("a || b "), piece("docs", 0)).read())
    }

    @Test
    fun `names the site a browser opens`() {
        val sites = listOf(
            "https://discord.com@evil.example/login" to "evil.example",
            "https://discord.com>@evil.example" to "evil.example",
            "HTTPS://EVIL.example:8080" to "evil.example:8080",
            "<https://evil.example>" to "evil.example",
            "https://evil.example?https://discord.com" to "evil.example",
            "https://evil.example#@discord.com" to "evil.example",
            "https://disc\u043Erd.com" to "xn--discrd-zqf.com",
            "https://discord\u3002com" to "discord.com",
            // Not messenger.com, which is another site.
            "https://me\u00DFenger.com" to "xn--meenger-1va.com",
            // No browser opens a site with a character that reverses the text after it.
            "https://a\u202Emoc.b" to "a?moc.b",
            // What the browser makes of these depends on how Discord reads the brackets and backslash.
            "https://discord.com(a)@evil.example" to "discord.com(a)@evil.example)",
            "https://discord.com\\@evil.example" to "discord.com\\@evil.example)"
        )
        assertEquals(sites.map { it.second }, sites.map { (address, _) -> maskedLinks("[a]($address)").single().site })
    }

    // Quotes are ranges over the whole text. The tag belongs to the quote its link ends, and moves the ones after it.
    @Test
    fun `keeps quotes around their text`() {
        receive("> x [a](https://a.example)\ny\n> [b](https://b.example) z")
        val message = draw(piece("x "), piece("a", 0), piece("\ny\n"), piece("b", 1), piece(" z"), ranges = listOf(0..3, 6..9))
        val text = message.spans().joinToString("") { it.text!! }
        val quotes = (message.getValue("paragraphs") as WireValue.Array).items.map { ViewProps.Paragraph(it as WireValue.Record) }
        assertEquals(
            listOf("x a \u00A0a.example\u00A0", "b \u00A0b.example\u00A0 z"),
            quotes.map { text.substring(it.start!!, it.end!!) }
        )
    }

    @Test
    fun `follows an edit and stays single when the chat redraws`() {
        receive("[a](https://old.example)")
        draw(piece("a", 0))
        receive("[a](https://new.example)", event = "MESSAGE_UPDATE")
        assertEquals("a <new.example>", textView(redraws.draw().single()).read())
        receive("a", event = "MESSAGE_UPDATE")
        assertEquals("a", draw(piece("a", 0)).read())
    }

    companion object {
        private var nextId = 7000
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var switch: Switch

        @JvmStatic
        @BeforeClass
        fun install() {
            FakeDiscord.install()
            switch = board.add("showLinkDestinations", "Chat", "Show link destinations", "", default = false, Applies.AT_ONCE)
                .also(::showLinkDestinations)
        }
    }
}
