// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

@file:Suppress("unused")

package app.bliola.patches.discord.appearance

import app.bliola.patches.discord.misc.phoenix.Applies
import app.bliola.patches.discord.misc.phoenix.EXTENSION_PACKAGE
import app.bliola.patches.discord.misc.phoenix.SwitchedFeature
import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch
import app.bliola.patches.discord.misc.phoenix.redirectCall
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.string

/**
 * Loads the bytes of an image by its URI. Phoenix names a standard emoji as emoji:// and its code points, and
 * its image is an asset.
 */
private object LoadImageFingerprint : Fingerprint(
    returnType = "[B",
    strings = listOf("picked://", "kept://"),
    filters = listOf(
        string("emoji://"),
        methodCall(definingClass = "Landroid/content/res/AssetManager;", name = "open", parameters = listOf("Ljava/lang/String;"))
    )
)

val appearancePatch = phoenixFeaturePatch(
    name = "Appearance",
    description = "Adds a switch in the Bliola menu to show your phone's own emoji.",
    group = "Appearance",
    features = listOf(
        // Must stay in sync with SYSTEM_EMOJI_KEY and SYSTEM_EMOJI_DEFAULT in SystemEmoji.kt.
        SwitchedFeature(
            label = "System emoji",
            description = "Shows your phone's own emoji instead of Discord's. Emoji your phone lacks keep Discord's image. " +
                    "Needs Android 8.",
            feature = "appearance/SystemEmoji;->systemEmoji",
            default = false,
            applies = Applies.AFTER_RESTART
        )
    )
) {
    LoadImageFingerprint.method.redirectCall(
        LoadImageFingerprint.instructionMatches.last().index,
        "${EXTENSION_PACKAGE}appearance/SystemEmoji;"
    )
}
