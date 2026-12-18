// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("unused")

package app.bliola.patches.discord.media

import app.bliola.patches.discord.misc.phoenix.Applies
import app.bliola.patches.discord.misc.phoenix.SwitchedFeature
import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch

val betterMediaQualityPatch = phoenixFeaturePatch(
    name = "Better media quality",
    description = "Adds switches in the Bliola menu to upload images and videos as they are or in higher quality. " +
            "Upload limits stay the same.",
    group = "Media",
    features = listOf(
        SwitchedFeature(
            label = "Better image quality",
            description = "Uploads images as they are and converts HEIC images in higher quality. Upload limits stay the same.",
            feature = "media/Media;->betterImageQuality",
            default = false,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Better video quality",
            description = "Uploads videos in higher quality. Upload limits stay the same.",
            feature = "media/Media;->betterVideoQuality",
            default = false,
            applies = Applies.AT_ONCE
        ),
        // Must stay after Better video quality, so a video uploadOriginalVideos sends on to Java keeps its preset.
        SwitchedFeature(
            label = "Upload original videos",
            description = "Uploads videos as they are when they fit your upload limit. Others may not be able to " +
                    "play some formats, such as HEVC, in Discord.",
            feature = "media/Media;->uploadOriginalVideos",
            default = false,
            applies = Applies.AT_ONCE
        )
    )
)

val editAttachmentsPatch = phoenixFeaturePatch(
    name = "Attach files when editing",
    description = "Adds a switch in the Bliola menu that adds files attached while editing a message to that message.",
    group = "Media",
    features = listOf(
        SwitchedFeature(
            label = "Attach files when editing",
            description = "Files you attach while editing a message are added to it when you save, " +
                    "instead of waiting for your next message.",
            feature = "media/EditAttachments;->addAttachmentsWhenEditing",
            default = true,
            applies = Applies.AT_ONCE
        )
    )
)

private const val FAVORITE_MEDIA_DESCRIPTION =
    "Adds a star to the media viewer that adds the image or video to your GIF favorites. This changes the GIF " +
            "favorites Discord syncs to your other devices, and is experimental."

val favoriteMediaPatch = phoenixFeaturePatch(
    name = "Favorite any media",
    description = FAVORITE_MEDIA_DESCRIPTION,
    group = "Media",
    // Opt-in at patch time; once included, its menu switch starts on.
    default = false,
    features = listOf(
        SwitchedFeature(
            label = "Favorite any media",
            description = FAVORITE_MEDIA_DESCRIPTION,
            feature = "media/FavoriteMedia;->favoriteAnyMedia",
            default = true,
            applies = Applies.AT_ONCE
        )
    )
)
