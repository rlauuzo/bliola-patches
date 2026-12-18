// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("FavoriteMedia")

package app.bliola.extension.discord.media

import app.bliola.extension.discord.chat.IMAGE
import app.bliola.extension.discord.layout.iconUri
import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.opaque
import app.reseam.discord.phoenix.ui.Copy
import app.reseam.discord.phoenix.ui.View
import app.reseam.discord.phoenix.ui.ViewProps
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityActions
import app.reseam.discord.phoenix.ui.accessibilityId
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.copy
import app.reseam.discord.phoenix.ui.height
import app.reseam.discord.phoenix.ui.page
import app.reseam.discord.phoenix.ui.src
import app.reseam.discord.phoenix.ui.tint
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.ui.width

private const val STAR = "bliola.favorite-media"

// The color of Discord's own star on a favorite GIF.
private const val FAVORITE_COLOR = 0xF0B232

private val VIDEO = view { kind("video") }
private val HEADER = view { accessibilityId("viewer-header") }
private val MENU = view { accessibilityId("viewer-more"); within(HEADER) }

// Discord's own star, which it shows for animated images and GIF videos only.
private val DISCORD_STAR = view { accessibilityId("viewer-favorite") }
private val PAGES = view { kind("hscroll") }
private val VIDEO_FILE = Regex("""\.(mp4|webm|mov)([?#]|$)""", RegexOption.IGNORE_CASE)

/**
 * A star beside the media viewer's menu that adds the image or video shown to Discord's GIF favorites or removes it,
 * where Discord shows no star of its own.
 */
fun favoriteAnyMedia(switch: Switch) {
    FavoriteGifs.follow()
    switch.gated {
        Views.append(view { child(MENU) }) { actions ->
            if (Views.all(DISCORD_STAR).isNotEmpty()) return@append null
            shown()?.let { gif -> FavoriteGifs.contains(gif.key) }?.let { star(actions, it) }
        }
        // A swipe changes the pages but not the header, so the star is drawn again for the media it brings.
        var last: String? = null
        Views.edit(PAGES) {
            val key = shown()?.key
            if (key != last) {
                last = key
                Views.refresh()
            }
        }
        Views.on(view { accessibilityId(STAR) }, "press") { _, _ ->
            shown()?.let { gif -> FavoriteGifs.contains(gif.key)?.let { FavoriteGifs.set(gif, !it) } }
            false
        }
    }
}

/** The media on the page the viewer shows, or null when no viewer is open or its media is not in yet. */
private fun shown(): FavoriteGif? {
    val header = Views.all(HEADER).firstOrNull() ?: return null
    val pages = header.ancestors.firstNotNullOfOrNull { it.find(PAGES) } ?: return null
    val page = pages.children.getOrNull(pages.page?.index ?: 0) ?: return null
    page.find(VIDEO)?.let { video -> return video.src?.let { gif(it, GifFormat.VIDEO, video) } }
    // A video's poster is an image at the video's own URL.
    return page.find(IMAGE)?.let { image -> image.uri?.let { gif(it, GifFormat.IMAGE, image) } }?.takeUnless { VIDEO_FILE.containsMatchIn(it.key) }
}

// The size comes from the nearest view the viewer gives one in points.
private fun gif(url: String, format: GifFormat, media: View): FavoriteGif? {
    if (!url.startsWith("https://")) return null
    val (width, height) = generateSequence(media) { it.parent }.firstNotNullOfOrNull { view ->
        view.width.points?.let { width -> view.height.points?.let { width to it } }
    } ?: return null
    return FavoriteGif(favoriteKey(url), url, format, width, height)
}

private val ViewProps.FloatOrString?.points get() = (this as? ViewProps.FloatOrString.Float)?.value?.toInt()?.takeIf { it > 0 }

private fun star(actions: View, favorite: Boolean): Copy? {
    val menu = actions.find(MENU) ?: return null
    return copy(menu) {
        edit(menu) {
            accessibilityId = STAR
            accessibilityLabel = if (favorite) "Remove from Favorites" else "Add to Favorites"
            accessibilityActions = emptyList()
        }
        edit(IMAGE) {
            uri = iconUri(if (favorite) "ic_mana_star" else "ic_mana_star_outline")
            if (favorite) tint = opaque(FAVORITE_COLOR)
        }
    }
}
