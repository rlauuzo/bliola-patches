// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.appearance

import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val WIRE_VERSION = 1

private val COLOR_PROPS = setOf(
    "activeBackground", "activeBackgroundGradient", "activeBorderColor", "background", "backgroundGradient", "bg",
    "bgBorder", "bgShadow", "borderColor", "color", "colors", "elevationColor", "focusBorderColor", "gradient", "handleColor",
    "loadingBackground", "maxTrackTint", "minTrackTint", "navScrimColor", "onTint", "overlayBackdrop", "placeholderColor",
    "refreshTint", "roleDot", "rowPlaceholder", "scrimColor", "selectionColor", "sweepFill", "textGradient", "thumbTint",
    "tint", "track"
)

/** The props that draw a view by a list of steps, such as a pressable view at rest and pressed. */
private val PROGRAM_PROPS = setOf("worklet", "draw", "drawEdits")

/** What the numbers in a prop are. In a program only an opaque one is a color, as others can be the bits of a float. */
private enum class Holds { COLORS, PROGRAM, OTHER }

/** The ops of a batch, in the order of their codes from 1. */
private enum class Op {
    CREATE, UPDATE, CHILDREN, DELETE, ROOT, FOCUS, SCROLL_TO, REQUEST_FRAME, MOTION, CHILD_EDITS, REVIVE, HANDED_ON
}

/** The kinds of values, in the order of their codes from 0. */
private enum class Tag { NULL, FALSE, TRUE, I32, I64, F64, STRING, ARRAY, RECORD, RECT, MAP, WORDS, WORDS_PATCH }

/**
 * Puts [wallpaper]'s colors in the batches of view ops Phoenix sends, in which a prop goes by its index in [props].
 * phoenix-runtime's own reader of them is internal, and decodes each value into an object.
 */
internal class ViewColors(props: Array<String>, private val wallpaper: Wallpaper) {
    private val holds = props.map { name ->
        when (name) {
            in COLOR_PROPS -> Holds.COLORS
            in PROGRAM_PROPS -> Holds.PROGRAM
            else -> Holds.OTHER
        }
    }

    /** From the first thing it cannot read on, [batch] keeps Discord's colors. */
    fun recolorInPlace(batch: ByteArray) {
        try {
            with(ByteBuffer.wrap(batch).order(ByteOrder.LITTLE_ENDIAN)) {
                val version = u8()
                check(version == WIRE_VERSION) { "view wire version $version" }
                while (hasRemaining()) op()
            }
        } catch (e: RuntimeException) {
            Log.w("Bliola", "cannot read all colors in a batch of ${batch.size} bytes", e)
        }
    }

    private fun ByteBuffer.op() {
        val code = u8()
        when (Op.entries.getOrNull(code - 1) ?: error("unknown view op $code")) {
            Op.CREATE -> { skip(4); skip(u16()); props() }
            Op.UPDATE -> { skip(4); props() }
            Op.CHILDREN, Op.HANDED_ON -> { skip(4); skipInts() }
            Op.DELETE, Op.MOTION -> skipInts()
            Op.ROOT, Op.REVIVE -> skip(4)
            Op.FOCUS -> if (u8() != 0) skip(4)
            Op.SCROLL_TO -> { skip(4); value(Holds.OTHER) }
            Op.REQUEST_FRAME -> Unit
            Op.CHILD_EDITS -> { skip(4); repeat(count()) { skip(8); skipInts() } }
        }
    }

    private fun ByteBuffer.props() = repeat(u16()) { value(holds[u16()]) }

    private fun ByteBuffer.value(holds: Holds) {
        val code = u8()
        when (Tag.entries.getOrNull(code) ?: error("unknown tag $code")) {
            Tag.NULL, Tag.FALSE, Tag.TRUE -> Unit
            Tag.I32 -> word(holds)
            Tag.I64 -> number(holds, long) { putLong(position() - Long.SIZE_BYTES, it) }
            Tag.F64 -> number(holds, double.toLong()) { putDouble(position() - Double.SIZE_BYTES, it.toDouble()) }
            Tag.STRING -> skip(count())
            Tag.ARRAY -> repeat(count()) { value(holds) }
            Tag.RECORD -> repeat(count()) { value(this@ViewColors.holds[u16()]) }
            Tag.RECT -> skip(16)
            Tag.MAP -> repeat(count()) { skip(count()); value(Holds.OTHER) }
            Tag.WORDS -> repeat(count()) { word(holds) }
            Tag.WORDS_PATCH -> { skip(4); repeat(u16()) { skip(2); word(holds) } }
        }
    }

    private inline fun number(holds: Holds, number: Long, replace: (Long) -> Unit) {
        if (holds == Holds.OTHER || holds == Holds.PROGRAM && number.toInt() ushr 24 != 0xFF) return
        val color = wallpaper.recolor(number)
        if (color != number) replace(color)
    }

    private fun ByteBuffer.word(holds: Holds) = number(holds, int.toLong()) { putInt(position() - Int.SIZE_BYTES, it.toInt()) }
}

private fun ByteBuffer.u8() = get().toInt() and 0xFF

private fun ByteBuffer.u16() = short.toInt() and 0xFFFF

// Each item takes at least a byte, so any other count is a misread.
private fun ByteBuffer.count() = int.also { check(it in 0..remaining()) { "count $it out of range" } }

private fun ByteBuffer.skip(bytes: Int) {
    position(position() + bytes)
}

private fun ByteBuffer.skipInts() = skip(Int.SIZE_BYTES * count())
