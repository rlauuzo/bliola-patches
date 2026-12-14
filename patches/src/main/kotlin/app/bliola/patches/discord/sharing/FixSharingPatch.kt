// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.sharing

import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction

/**
 * Starts Phoenix in the app's process.
 */
private object StartPhoenixFingerprint : Fingerprint(
    definingClass = "Lcom/discord/nativeapp/FatClient;",
    name = "start",
    parameters = listOf("Landroid/app/Application;", "Z")
)

@Suppress("unused")
val fixSharingPatch = phoenixFeaturePatch(
    name = "Fix sharing with Phoenix",
    description = "Loads your channels when you share to Discord. Discord's share page does not use Phoenix, so " +
            "this keeps a second copy of your login in the app's private storage until you log out.",
    feature = "sharing/ShareLogin;->copyLoginForSharing"
) {
    StartPhoenixFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, Lapp/bliola/extension/discord/sharing/ShareLogin;->setApplication(Landroid/app/Application;)V"
    )
}
