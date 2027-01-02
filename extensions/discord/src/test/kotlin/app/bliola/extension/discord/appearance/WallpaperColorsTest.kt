// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.appearance

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.reseam.discord.phoenix.host.AppState
import app.reseam.discord.phoenix.host.DatePickerDialog
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Scanner
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.BeforeClass

class WallpaperColorsTest {
    private fun recolored(theme: AppState.SetTheme): AppState.SetTheme {
        Host.invoke(FakeDiscord.phoenixCall(AppState.SetTheme, theme))
        return sent
    }

    @Test
    fun `gives the native theme the phone's colors but leaves its handle and its other colors`() {
        val theme = AppState.SetTheme(
            handle = 0xFF242429, dark = true, background = 0xFF242429, brand = 0xFF5865F2, danger = 0xFFDA373C
        )
        val sent = recolored(theme)

        assertEquals(0xFF242429, sent.handle)
        assertEquals(WALLPAPER.recolor(0xFF242429), sent.background)
        assertEquals(WALLPAPER.recolor(0xFF5865F2), sent.brand)
        assertEquals(0xFFDA373C, sent.danger)
        assertEquals(null, sent.surface)
    }

    // A new version of the runtime can add a color, which would stay Discord's.
    @Test
    fun `leaves out none of the native theme's colors`() {
        val colors = AppState.SetTheme::class.java.methods
            .filter { it.name.startsWith("set") && it.parameterTypes.contentEquals(arrayOf(Long::class.javaObjectType)) }
            .map { it.name.removePrefix("set") } - "Handle"
        val theme = AppState.SetTheme(handle = 1, dark = true)
        colors.forEach { theme.javaClass.getMethod("set$it", Long::class.javaObjectType).invoke(theme, 0xFF242429) }

        val sent = recolored(theme)

        val expected = colors.associateWith { WALLPAPER.recolor(0xFF242429) }
        assertEquals(expected, colors.associateWith { sent.javaClass.getMethod("get$it").invoke(sent) })
    }

    @Test
    fun `gives the date picker and the scanner the phone's colors`() {
        lateinit var picker: DatePickerDialog.Open
        lateinit var scanner: Scanner.ScanQr
        Host.on(DatePickerDialog.Open) { call -> true.also { picker = call } }
        Host.on(Scanner.ScanQr) { call -> true.also { scanner = call } }

        val open = DatePickerDialog.Open(
            id = 1, title = "", max = "", min = "", dark = true, confirmText = "", cancelText = "", date = "", buttonColor = 0xFF5865F2
        )
        Host.invoke(FakeDiscord.phoenixCall(DatePickerDialog.Open, open))
        val scan = Scanner.ScanQr(id = 1, source = "", closeLabel = "", closeColor = 0xFF242429, frameColor = 0xFF5865F2)
        Host.invoke(FakeDiscord.phoenixCall(Scanner.ScanQr, scan))

        assertEquals(WALLPAPER.recolor(0xFF5865F2), picker.buttonColor)
        assertEquals(WALLPAPER.recolor(0xFF5865F2), scanner.frameColor)
        assertEquals(WALLPAPER.recolor(0xFF242429), scanner.closeColor)
    }

    companion object {
        private lateinit var sent: AppState.SetTheme

        @BeforeClass
        @JvmStatic
        fun recolorTheme() {
            FakeDiscord.install()
            recolorNativeParts(WALLPAPER)
            Host.on(AppState.SetTheme) { theme -> true.also { sent = theme } }
        }
    }
}
