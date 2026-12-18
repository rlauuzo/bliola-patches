// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.settings

/** The colors of the menu in each of Discord's themes, as ARGB. [lightBars] asks for dark system bar icons. */
enum class Theme(
    val page: Long,
    val group: Long,
    val text: Long,
    val muted: Long,
    val divider: Long,
    val press: Long,
    val switchOff: Long,
    val lightBars: Boolean
) {
    DARK(0xFF111214, 0xFF1C1D22, 0xFFF2F3F5, 0xFF949BA4, 0x0FFFFFFF, 0x14FFFFFF, 0xFF80848E, false),
    ONYX(0xFF000000, 0xFF121214, 0xFFF2F3F5, 0xFF949BA4, 0x12FFFFFF, 0x14FFFFFF, 0xFF80848E, false),
    LIGHT(0xFFFFFFFF, 0xFFF2F3F5, 0xFF060607, 0xFF4E5058, 0x14060607, 0x14060607, 0xFF80848E, true);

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
