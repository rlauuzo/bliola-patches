// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.appearance

import android.util.Log
import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.ViewBatch
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.wire
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

private const val GREY = 0xFF242429
private const val BLURPLE = 0xFF5865F2
private const val RED = 0xFFDA373C

class ViewColorsTest {
    private val colors = ViewColors(FakeDiscord.VIEW_PROPS.toTypedArray(), WALLPAPER)
    private val grey = WALLPAPER.recolor(GREY)
    private val blurple = WALLPAPER.recolor(BLURPLE)

    /** Checks that the batch [build] makes of Discord's grey and blurple becomes the one it makes of the phone's. */
    private fun assertRecolored(build: ViewBatch.(grey: Long, blurple: Long) -> Unit) {
        val batch = ViewBatch().apply { build(GREY, BLURPLE) }.bytes()
        val expected = ViewBatch().apply { build(grey, blurple) }.bytes()
        assertNotEquals(batch.toList(), expected.toList())

        colors.recolorInPlace(batch)

        assertContentEquals(expected, batch)
    }

    /** A record as the runtime keeps one, by the ids of its keys. */
    private fun record(vararg fields: Pair<String, WireValue>): WireValue =
        WireValue.Record(fields.associateTo(linkedMapOf()) { (name, value) -> ViewBatch.index(name) to value })

    private fun array(vararg items: WireValue): WireValue = WireValue.Array(items.asList())

    private fun words(vararg words: Long): WireValue = WireValue.Words(IntArray(words.size) { words[it].toInt() })

    private fun op(write: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).apply(write).run { array().copyOf(position()) }

    private fun ByteBuffer.prop(name: String) = putShort(ViewBatch.index(name).toShort())

    private fun ViewBatch.background(color: Long) = create(9, "view", mapOf("background" to wire(color)))

    @Test
    fun `replaces a color whatever kind of number carries it`() = assertRecolored { grey, _ ->
        create(1, "view", mapOf("background" to wire(grey)))
        create(2, "view", mapOf("background" to wire(grey.toInt())))
        create(3, "view", mapOf("background" to wire(grey.toDouble())))
        create(4, "view", mapOf("background" to wire(grey.toInt().toDouble())))
    }

    @Test
    fun `replaces the colors inside gradients and spans`() = assertRecolored { grey, blurple ->
        create(1, "view", mapOf("gradient" to array(wire(grey), wire(RED), wire(blurple)), "colors" to array(array(wire(grey)))))
        create(2, "text", mapOf("spans" to array(
            record("text" to wire("a"), "start" to wire(GREY), "color" to wire(grey)),
            record("link" to record("color" to wire(blurple), "end" to wire(BLURPLE)))
        )))
    }

    @Test
    fun `keeps a number that only looks like a color`() = assertRecolored { grey, _ ->
        create(1, "view", mapOf("count" to wire(GREY), "range" to array(wire(GREY), wire(BLURPLE)), "value" to words(GREY)))
        create(2, "view", mapOf("color" to record("count" to wire(GREY)), "background" to wire(0.5)))
        background(grey)
    }

    @Test
    fun `replaces the colors of a ring, of an image's backing and of the rows a list shows first`() = assertRecolored { grey, blurple ->
        create(1, "ring", mapOf("color" to wire(blurple), "track" to wire(grey), "sweepFill" to wire(blurple)))
        create(2, "image", mapOf("overlayBackdrop" to wire(grey)))
        create(3, "list", mapOf("rowPlaceholder" to array(wire(grey), wire(grey), wire(blurple), wire(48), wire(0.5))))
    }

    // As a color, -8 is 0xFFFFFFF8 and -260 is 0xFFFFFEFC, both greys.
    @Test
    fun `keeps the distances beside a span's colors`() = assertRecolored { grey, blurple ->
        create(1, "text", mapOf("spans" to array(record(
            "bgShadow" to array(wire(grey), wire(4.0), wire(-8.0), wire(-260)),
            "bgBand" to array(wire(-8), wire(-4.5)),
            "roleDot" to array(wire(-8.0), wire(3.0), wire(blurple), wire(1.0), wire(grey), wire(-1L), wire(grey), wire(2.0), wire(blurple))
        ))))
    }

    @Test
    fun `replaces the opaque words of a worklet`() = assertRecolored { grey, blurple ->
        create(1, "pressable", mapOf("worklet" to words(3, grey, 0x80242429, -8, -260, blurple, 0x242429)))
    }

    // A drawing holds its distances as the bits of a float. 0xC0202020, a translucent grey as a color, is about -2.5.
    @Test
    fun `replaces the opaque words of a drawing`() = assertRecolored { grey, blurple ->
        create(1, "draw", mapOf("draw" to array(wire(2), wire(blurple), wire(0xC0202020)), "drawEdits" to words(1, grey, 0xC0202020)))
    }

    @Test
    fun `replaces the words a worklet changes of an earlier one`() = assertRecolored { grey, blurple ->
        create(1, "pressable", mapOf("worklet" to words(3, grey)))
        raw(op {
            put(2).putInt(1).putShort(1).prop("worklet")
            put(12).putInt(0).putShort(2)
            putShort(1).putInt(blurple.toInt())
            putShort(0).putInt(-8)
        })
        background(grey)
    }

    @Test
    fun `reads past every op without colors`() = assertRecolored { grey, _ ->
        children(1, listOf(2, 3))
        delete(listOf(GREY.toInt()))
        raw(op { put(5).putInt(1) })
        raw(op { put(6).put(1).putInt(1) })
        raw(op { put(6).put(0) })
        raw(op { put(7).putInt(1).put(3).putInt(GREY.toInt()) })
        raw(op { put(8) })
        raw(op { put(9).putInt(1).putInt(7) })
        raw(op { put(10).putInt(1).putInt(1).putInt(0).putInt(0).putInt(1).putInt(5) })
        revive(1)
        raw(op { put(12).putInt(1).putInt(1).putInt(5) })
        background(grey)
    }

    @Test
    fun `reads past every value without colors`() = assertRecolored { grey, _ ->
        create(1, "view", mapOf(
            "text" to wire("some text"),
            "enabled" to wire(true),
            "hidden" to wire(false),
            "label" to WireValue.Null,
            "margin" to WireValue.Rect(1f, 2f, 3f, 4f),
            "value" to WireValue.Dict(mapOf("key" to wire(7), "other" to wire("text")))
        ))
        background(grey)
    }

    // The ops Discord adds in an upgrade can carry colors too, but must not keep its views from showing.
    @Test
    fun `leaves Discord's colors after an op it does not know, with one warning`() {
        Log.warnings.clear()

        assertRecolored { grey, _ ->
            background(grey)
            raw(op { put(13).putInt(1) })
            background(GREY)
        }

        assertEquals(1, Log.warnings.size)
    }

    @Test
    fun `leaves a batch that ends early as far as it goes`() {
        val batch = ViewBatch().background(GREY).background(GREY).bytes().dropLast(3).toByteArray()
        val expected = ViewBatch().background(grey).background(GREY).bytes().dropLast(3).toByteArray()

        colors.recolorInPlace(batch)

        assertContentEquals(expected, batch)
    }
}
