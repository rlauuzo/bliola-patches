// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.layout

import app.bliola.patches.discord.misc.phoenix.phoenixBridgePatch
import app.bliola.patches.discord.misc.phoenix.registerPhoenixFeature
import app.bliola.patches.discord.shared.Constants.COMPATIBILITY_DISCORD
import app.morphe.patcher.patch.patch

@Suppress("unused")
val hideGiftButtonPatch = patch(
    name = "Hide gift button",
    description = "Hides the gift button next to the message box."
) {
    compatibleWith(COMPATIBILITY_DISCORD)

    dependsOn(phoenixBridgePatch)

    execute {
        registerPhoenixFeature("layout/HideGiftButton")
    }
}
