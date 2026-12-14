// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.sharing

import app.bliola.patches.discord.misc.phoenix.phoenixFeaturePatch
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction

private const val SHARING = "Lapp/bliola/extension/discord/sharing/Sharing;"

/**
 * Starts Phoenix in the app's process.
 */
private object StartPhoenixFingerprint : Fingerprint(
    definingClass = "Lcom/discord/nativeapp/FatClient;",
    name = "start",
    parameters = listOf("Landroid/app/Application;", "Z")
)

private object ReactNativeRequestFingerprint : Fingerprint(
    definingClass = "Lcom/facebook/react/modules/network/NetworkingModule;",
    name = "sendRequest"
)

/**
 * Opens Discord after the share page sent the message.
 */
private object OpenAfterSharingFingerprint : Fingerprint(
    definingClass = "Lcom/discord/share/ShareManagerModule;",
    name = "launchApp"
)

@Suppress("unused")
val fixSharingPatch = phoenixFeaturePatch(
    name = "Fix sharing with Phoenix",
    description = "Loads your channels when you share to Discord, and opens the one you shared to. Discord's " +
            "share page does not use Phoenix, so this keeps a second copy of your login in the app's private " +
            "storage until you log out.",
    feature = "sharing/Sharing;->fixSharing"
) {
    StartPhoenixFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, $SHARING->setApplication(Landroid/app/Application;)V"
    )

    ReactNativeRequestFingerprint.method.addInstruction(
        0,
        "invoke-static/range { p1 .. p2 }, $SHARING->onReactNativeRequest(Ljava/lang/String;Ljava/lang/String;)V"
    )

    OpenAfterSharingFingerprint.method.addInstruction(
        0,
        "invoke-static { }, $SHARING->onShared()V"
    )
}
