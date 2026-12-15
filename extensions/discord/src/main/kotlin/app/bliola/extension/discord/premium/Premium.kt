// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Premium")

package app.bliola.extension.discord.premium

import app.bliola.extension.discord.layout.icon
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.ui.KeyedIds
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.record
import app.reseam.discord.phoenix.ui.scale
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import java.net.URLEncoder

private val IMAGE = view { kind("image") }
private val COMPOSER = view { accessibilityId("composer") }
private val LOCKED = icon("ic_mana_lock")
private val CustomEmoji = KeyedIds("expression.emoji:custom:")
private val Sticker = KeyedIds("expression.sticker:")
private val LockedEmoji = CustomEmoji.where(view { contains(LOCKED) })
private val LockedSticker = Sticker.where(view { contains(LOCKED) })
private val STICKER_IMAGE = Regex("^(https://media\\.discordapp\\.net/stickers/\\d+\\.(?:png|gif|webp))\\?")
private val MARKDOWN_LABEL_SPECIAL = Regex("""([\\\[\]*_~])""")

fun localThemes(switch: Switch) {
    // LocalNitro's READY handler must run first so LocalThemes sees whether Discord already granted CLIENT_THEMES.
    LocalNitro.enableFor(switch, LocalNitro.CLIENT_THEMES)
    LocalThemes.install(switch)
}

fun premiumAppIcons(switch: Switch) = switch.gated { AppIcons.install() }

fun betterStreamQuality(switch: Switch) =
    LocalNitro.enableFor(switch, LocalNitro.STREAM_MID_QUALITY, LocalNitro.STREAM_HIGH_QUALITY)

// A locked emoji goes into the message as a link to its image, pasted the way Discord takes pasted text.
fun freemoji(switch: Switch) = switch.gated {
    Views.on(LockedEmoji, "press") { cell, id, _ ->
        val name = cell.accessibilityLabel ?: return@on true
        val animated = cell.find(IMAGE)?.uri?.contains("animated=true") == true
        paste(formatFreemoji(id, name, animated))
        false
    }
}

// A locked sticker goes into the message as a link to its image; Lottie stickers have none and stay locked.
fun stickerLinks(switch: Switch) = switch.gated {
    Views.on(LockedSticker, "press") { cell, _, _ ->
        val label = cell.accessibilityLabel ?: return@on true
        val image = cell.find(view { matching(IMAGE); has(View::scale, "fit") })?.uri
        val link = formatStickerLink(label, image) ?: return@on true
        paste(link)
        false
    }
}

internal fun formatFreemoji(id: String, name: String, animated: Boolean): String {
    val encoded = URLEncoder.encode(name, "UTF-8")
    val url = "https://cdn.discordapp.com/emojis/$id.webp?size=48&name=$encoded" +
            if (animated) "&animated=true" else ""
    return "[$name]($url)"
}

internal fun formatStickerLink(label: String, imageUri: String?): String? {
    val url = imageUri?.let(STICKER_IMAGE::find)?.groupValues?.get(1) ?: return null
    val escaped = MARKDOWN_LABEL_SPECIAL.replace(label) { """\${it.value}""" }
    return "[$escaped]($url?size=256)"
}

// Into the composer the way Discord takes pasted text, at its cursor.
private fun paste(text: String) = Views.all(COMPOSER).forEach { Views.send(it, "pasteText", record("text" to wire(text))) }
