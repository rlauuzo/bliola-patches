// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("WallpaperColors")

package app.bliola.extension.discord.appearance

import android.os.Build
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.application
import app.reseam.discord.phoenix.host.AppState
import app.reseam.discord.phoenix.host.DatePickerDialog
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Scanner

/** Null while the switch is off or unavailable. Set before Phoenix starts. */
@Volatile
internal var wallpaper: Wallpaper? = null
    private set

// An early feature, as the lock screen can show before Phoenix starts.
fun wallpaperColors(switch: Switch) {
    if (lacksWallpaperColors(switch) || !switch.enabled) return
    wallpaper = Wallpaper(
        neutrals = palette(android.R.color.system_neutral1_0),
        accents = palette(android.R.color.system_accent1_0),
        blurples = blurples().split(' ').map { it.toInt(16) }
    )
}

/** Whether this Android is too old to have the wallpaper's colors. If so, it marks [switch] as unavailable. */
internal fun lacksWallpaperColors(switch: Switch): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return false
    switch.unavailableReason = { "Needs Android 12." }
    switch.onWhileUnavailable = false
    return true
}

/** The patch fills this in with Discord's blurples, as RGB in hex with a space between them. */
fun blurples(): String = throw NotImplementedError()

/** The system's 13 shades from [white] to black, whose ids Android numbers one after another. */
private fun palette(white: Int) = List(13) { application.getColor(white + it) }

internal fun wallpaperColor(argb: Long): Long = wallpaper?.recolor(argb) ?: argb

/** Recolors the parts of Discord that Android draws, whose colors Phoenix sends apart from its views. */
internal fun recolorNativeParts(wallpaper: Wallpaper) {
    val colors = listOf(
        AppState.SetTheme::text,
        AppState.SetTheme::textDefault,
        AppState.SetTheme::textMuted,
        AppState.SetTheme::background,
        AppState.SetTheme::windowBackground,
        AppState.SetTheme::baseLow,
        AppState.SetTheme::surface,
        AppState.SetTheme::surfaceHigh,
        AppState.SetTheme::raised,
        AppState.SetTheme::raisedBorder,
        AppState.SetTheme::border,
        AppState.SetTheme::pressed,
        AppState.SetTheme::ripple,
        AppState.SetTheme::brand,
        AppState.SetTheme::brandText,
        AppState.SetTheme::danger,
        AppState.SetTheme::sliderTrack,
        AppState.SetTheme::scrim,
        AppState.SetTheme::navScrim
    )
    Host.edit(AppState.SetTheme) { theme ->
        colors.forEach { color -> color.get(theme)?.let { color.set(theme, wallpaper.recolor(it)) } }
    }
    Host.edit(DatePickerDialog.Open) { picker -> picker.buttonColor = picker.buttonColor?.let(wallpaper::recolor) }
    Host.edit(Scanner.ScanQr) { scanner ->
        scanner.frameColor = scanner.frameColor?.let(wallpaper::recolor)
        scanner.closeColor = scanner.closeColor?.let(wallpaper::recolor)
    }
}
