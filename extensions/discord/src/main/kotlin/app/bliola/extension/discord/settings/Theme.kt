// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.settings

/**
 * The colors of the menu in each of Discord's themes, as ARGB. [muted] is for section titles and icons, and [edge]
 * outlines the search field and a switch that is off. [lightBars] asks for dark system bar icons.
 */
enum class Theme(
    val page: Long,
    val group: Long,
    val text: Long,
    val muted: Long,
    val description: Long,
    val field: Long,
    val edge: Long,
    val divider: Long,
    val press: Long,
    val switchOff: Long,
    val lightBars: Boolean
) {
    DARK(0xFF242429, 0xFF2E2E34, 0xFFFBFBFB, 0xFFABACB2, 0xFF96979E, 0xFF202024, 0x16FFFFFF, 0x0FFFFFFF, 0x14FFFFFF, 0xFF28282D, false),
    ONYX(0xFF000000, 0xFF121214, 0xFFFBFBFB, 0xFFABACB2, 0xFF96979E, 0xFF0A0A0C, 0x1CFFFFFF, 0x12FFFFFF, 0x14FFFFFF, 0xFF0A0A0C, false),
    LIGHT(0xFFFFFFFF, 0xFFF2F3F5, 0xFF060607, 0xFF4E5058, 0xFF5C5E66, 0xFFFFFFFF, 0x29060607, 0x14060607, 0x14060607, 0xFF80848E, true);

    /** The Android theme for a full-screen dialog in these colors. */
    val style get() = if (lightBars) android.R.style.Theme_Material_Light_NoActionBar else android.R.style.Theme_Material_NoActionBar

    companion object {
        /**
         * The theme of the page a pressed view is on, from the [backgrounds] of that view and its ancestors,
         * innermost first. [night] decides when none is opaque.
         */
        fun of(backgrounds: List<Long?>, night: Boolean): Theme {
            // The nearest opaque background can be the profile's banner, in the user's own color.
            val page = backgrounds.lastOrNull { it != null && it ushr 24 and 0xFF == 0xFFL }
                ?: return if (night) DARK else LIGHT
            val red = page ushr 16 and 0xFF
            val green = page ushr 8 and 0xFF
            val blue = page and 0xFF
            return when {
                red + green + blue == 0L -> ONYX
                0.2126 * red + 0.7152 * green + 0.0722 * blue > 0.5 * 0xFF -> LIGHT
                else -> DARK
            }
        }
    }
}
