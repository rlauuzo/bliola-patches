// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.appearance

import kotlin.math.pow
import kotlin.math.roundToInt

private const val GREY_SPREAD = 14
/** As colors, these are invisible, or opaque with full red, of which the greys are almost white. */
private val PLAIN_NUMBERS = -0x10000..0xFFFFFF

/**
 * Turns Discord's greys into shades of [neutrals] and its [blurples] into shades of [accents]. A color keeps its WCAG
 * relative luminance, so texts keep their contrast. The colors are RGB, and each palette includes white and black.
 */
internal class Wallpaper(neutrals: List<Int>, accents: List<Int>, blurples: List<Int>) {
    private val greysByLuma = Palette(neutrals).let { palette -> IntArray(256) { palette.shade(linear(it)) } }
    private val blurples = Palette(accents).let { palette -> blurples.associateWith { palette.shade(luminance(it)) } }

    /** [argb] in the phone's colors. Only its low 24 bits change, so the number can be signed or not. */
    fun recolor(argb: Long): Long {
        if (argb.toInt() in PLAIN_NUMBERS) return argb
        val rgb = argb.toInt() and 0xFFFFFF
        val color = (if (rgb.isGrey) greysByLuma[luma(rgb)] else blurples[rgb]) ?: return argb
        return argb - rgb + color
    }
}

/** A color with each channel linear, in which [luminance] is linear too. */
private class LinearColor(rgb: Int) {
    val red = linear(rgb.red)
    val green = linear(rgb.green)
    val blue = linear(rgb.blue)
    val luminance = luminance(rgb)
}

private class Palette(colors: List<Int>) {
    private val stops = colors.map(::LinearColor).sortedBy { it.luminance }

    fun shade(luminance: Double): Int {
        val above = stops.indexOfFirst { it.luminance >= luminance }
        val light = if (above == -1) stops.last() else stops[above]
        val dark = if (above > 0) stops[above - 1] else light
        val amount = if (light === dark) 0.0 else (luminance - dark.luminance) / (light.luminance - dark.luminance)
        fun channel(of: (LinearColor) -> Double) = encoded(of(dark) + amount * (of(light) - of(dark)))
        return (channel { it.red } shl 16) or (channel { it.green } shl 8) or channel { it.blue }
    }
}

private val Int.red get() = this ushr 16 and 0xFF
private val Int.green get() = this ushr 8 and 0xFF
private val Int.blue get() = this and 0xFF

private val Int.isGrey get() = maxOf(red, green, blue) - minOf(red, green, blue) <= GREY_SPREAD

private fun luma(rgb: Int) = weighted(rgb.red.toDouble(), rgb.green.toDouble(), rgb.blue.toDouble()).roundToInt()

private fun luminance(rgb: Int) = weighted(linear(rgb.red), linear(rgb.green), linear(rgb.blue))

private fun weighted(red: Double, green: Double, blue: Double) = 0.2126 * red + 0.7152 * green + 0.0722 * blue

private fun linear(channel: Int): Double {
    val value = channel / 255.0
    return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
}

private fun encoded(linear: Double): Int =
    (255 * if (linear <= 0.0031308) linear * 12.92 else 1.055 * linear.pow(1 / 2.4) - 0.055).roundToInt()
