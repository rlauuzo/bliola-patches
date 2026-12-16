// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("unused")

package app.bliola.patches.discord.media

import app.bliola.patches.discord.misc.phoenix.Applies
import app.bliola.patches.discord.misc.phoenix.SwitchedFeature
import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch

val betterMediaQualityPatch = phoenixFeaturePatch(
    name = "Better media quality",
    description = "Adds switches in the Bliola menu to upload images and videos in higher quality. " +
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
        )
    )
)

val editAttachmentsPatch = phoenixFeaturePatch(
    name = "Edit message attachments",
    description = "Adds switches in the Bliola menu to add attachments to sent messages, replace " +
            "attachments, and remove the last attachment on a message.",
    group = "Media",
    features = listOf(
        SwitchedFeature(
            label = "Add attachments to a message",
            description = "Adds an Add Attachments option to the long-press menu on your own messages.",
            feature = "media/EditAttachments;->addAttachments",
            default = true,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Replace an attachment",
            description = "Adds a Replace Attachment option to the long-press menu on attachments you sent.",
            feature = "media/EditAttachments;->replaceAttachment",
            default = true,
            applies = Applies.AT_ONCE
        ),
        SwitchedFeature(
            label = "Remove a single attachment",
            description = "Adds a Remove Attachment option when Discord hides it because the message has no text. " +
                    "Asks before deleting the message.",
            feature = "media/EditAttachments;->removeLastAttachment",
            default = true,
            applies = Applies.AT_ONCE
        )
    )
)
