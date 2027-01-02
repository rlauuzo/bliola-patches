// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.appearance

import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Android's own palettes, which it shows without a wallpaper to take colors from. */
internal val WALLPAPER = Wallpaper(
    neutrals = listOf(
        0xFFFFFF, 0xFEFBFF, 0xF1F0F7, 0xE2E2E9, 0xC6C6CD, 0xABABB1, 0x909097, 0x76777D, 0x5D5E64, 0x45464C, 0x2F3036,
        0x1A1B20, 0x000000
    ),
    accents = listOf(
        0xFFFFFF, 0xFEFBFF, 0xEEF0FF, 0xD9E2FF, 0xB0C6FF, 0x94AAE4, 0x7A90C8, 0x6076AC, 0x475D92, 0x2F4578, 0x152E60,
        0x001945, 0x000000
    ),
    blurples = listOf(0x5865F2, 0x4752C4, 0xDEE0FC)
)

class WallpaperTest {
    // Neutrals far from grey, so a neutral that is skipped or read from the wrong channel shows.
    private val green = Wallpaper(listOf(0xFFFFFF, 0xC0E0C8, 0x50A070, 0x105020, 0x000000), listOf(0xFFFFFF, 0x000000), emptyList())

    private fun luminance(argb: Long): Double = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (shift, weight) ->
        val channel = (argb ushr shift and 0xFF) / 255.0
        weight * if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
    }

    private fun assertAsLight(from: Long, to: Long) {
        val (dark, light) = listOf(luminance(from), luminance(to)).sorted()
        assertTrue((light + 0.05) / (dark + 0.05) < 1.02, "${from.toString(16)} became ${to.toString(16)}")
    }

    @Test
    fun `gives every grey a neutral of its own lightness`() {
        for (grey in 1..254) {
            val from = 0xFF000000 + grey * 0x10101L
            val to = green.recolor(from)

            assertAsLight(from, to)
            assertTrue((to ushr 8 and 0xFF) > (to ushr 16 and 0xFF), "${from.toString(16)} became ${to.toString(16)}")
        }
    }

    @Test
    fun `takes the cool greys of Discord's themes for greys`() {
        for (grey in listOf(0xFF242429, 0xFF393A41, 0xFF97979F, 0xFF80848E)) {
            val to = green.recolor(grey)

            assertNotEquals(grey, to)
            assertAsLight(grey, to)
        }
    }

    // The three dark greys are 3 to 5 steps of blue from a tint of 0x777296, so a looser match would leave them too.
    @Test
    fun `leaves the gradient's tints but still takes Discord's greys`() {
        green.keepTints(listOf(0xA66736, 0x777296))

        for (tint in listOf(0xFF140C06, 0xFF1F1E27, 0xFF24232E, 0xFFEFEEF2)) assertEquals(tint, green.recolor(tint))
        for (grey in listOf(0xFF121214, 0xFF1A1A1E, 0xFF242429, 0xFF97979F)) assertNotEquals(grey, green.recolor(grey))
    }

    @Test
    fun `keeps white and black`() {
        assertEquals(0xFFFFFFFF, green.recolor(0xFFFFFFFF))
        assertEquals(0xFF000000, green.recolor(0xFF000000))
    }

    // A neutral between two of the system's is the mix of both that is as light.
    @Test
    fun `lands on the system's own shade for a grey as light as one`() {
        assertEquals(0xFF76777D, WALLPAPER.recolor(0xFF777777))
    }

    @Test
    fun `gives a blurple an accent of its own lightness`() {
        for (blurple in listOf(0xFF5865F2, 0xFF4752C4, 0xFFDEE0FC)) {
            val to = WALLPAPER.recolor(blurple)

            assertNotEquals(blurple, to)
            assertAsLight(blurple, to)
        }
    }

    @Test
    fun `keeps every other color, a role's that is almost blurple too`() {
        for (color in listOf(0xFF5865F3, 0xFFDA373C, 0xFF23A55A, 0xFFF0B232, 0xFF00A8FC)) assertEquals(color, WALLPAPER.recolor(color))
    }

    @Test
    fun `keeps alpha`() {
        val grey = WALLPAPER.recolor(0xFF97979F) and 0xFFFFFF

        assertEquals(0x14000000 + grey, WALLPAPER.recolor(0x1497979F))
    }

    // A small plain number is a color without alpha, 0x242429 among them.
    @Test
    fun `keeps a number without alpha`() {
        assertEquals(0x242429, WALLPAPER.recolor(0x242429))
    }
}
