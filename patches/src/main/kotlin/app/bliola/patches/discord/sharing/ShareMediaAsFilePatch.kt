// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.sharing

import app.bliola.patches.discord.misc.phoenix.Applies
import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch

@Suppress("unused")
val shareMediaAsFilePatch = phoenixFeaturePatch(
    name = "Share media as file",
    description = "Sends the picture or video itself, not its link, when you share from the full-screen " +
            "viewer. Discord is still testing this feature.",
    feature = "sharing/ShareMedia;->shareMediaAsFile",
    default = false,
    applies = Applies.AFTER_RESTART
)
