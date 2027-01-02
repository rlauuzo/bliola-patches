// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.appearance

import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WallpaperColorsTest {
    private fun colors(items: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse("<resources>$items</resources>".byteInputStream())

    @Test
    fun `reads the numbered shades of blurple and brand, each once`() {
        val colors = colors(
            """
                <color name="blurple_50">#ff5865f2</color>
                <color name="brand_500">#ff5865f2</color>
                <color name="brand_560">#ff4752c4</color>
                <color name="brand_dark_background">#ff000000</color>
                <color name="blurple_twilight_background">#ff2547c4</color>
                <color name="brand_new_500_alpha_20">#335865f3</color>
                <color name="blue_new_80">#ff003064</color>
            """
        )

        assertEquals(setOf(0x5865F2, 0x4752C4), blurples(colors))
    }

    // Without a blurple the switch would change only the greys.
    @Test
    fun `fails when Discord names no blurple`() {
        assertFailsWith<IllegalStateException> { blurples(colors("""<color name="blue_50">#ff0000ff</color>""")) }
    }
}
