// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.misc.phoenix

import app.bliola.patches.discord.shared.Constants.COMPATIBILITY_DISCORD
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.all.misc.hex.hexPatch

/**
 * The check of the 2026-11-phoenix-app-access experiment grants access early for some accounts.
 * Removing the branch over that early return grants access to every account.
 *
 * ```
 * 40 01 00 54  b.eq  (evaluate the experiment)
 * 48 00 80 52  mov   w8, #2 (granted)
 * 7f 06 00 f9  str   xzr, [x19, #8]
 * 68 02 00 39  strb  w8, [x19]
 * ```
 */
private val unlockPhoenixAccessPatch = hexPatch(block = {
    "40 01 00 54 48 00 80 52 7f 06 00 f9 68 02 00 39" asPatternTo
            "1f 20 03 d5 48 00 80 52 7f 06 00 f9 68 02 00 39" inFile
            "lib/arm64-v8a/liblibdiscord_wasm_host.so"
})

/**
 * Phoenix's animations can produce NaN, and Discord crashes when it rounds a border width that is NaN.
 */
private val skipInvalidBorderWidthPatch = patch {
    execute {
        AnimatedValueFingerprint.method.apply {
            val constructorIndex = AnimatedValueFingerprint.instructionMatches.last().index
            // The new object's register is free until the instruction before its constructor creates it.
            val (free, width) = getInstruction(constructorIndex).registersUsed

            addInstructionsAtControlFlowLabel(
                constructorIndex - 1,
                """
                    invoke-static { v$width }, Ljava/lang/Float;->isNaN(F)Z
                    move-result v$free
                    if-eqz v$free, :valid
                    const/4 v$free, 0x0
                    return v$free
                    :valid
                    nop
                """
            )
        }
    }
}

/**
 * A video that goes fullscreen while it plays inline moves its player to the fullscreen view, which shows the
 * video's preview until the player reports a first frame. The fullscreen view then reuses the texture the player
 * already draws into, so no first frame is reported and the preview stays over the video until a seek.
 */
private val hidePreviewOverPlayingVideoPatch = patch {
    execute {
        VideoViewAttachFingerprint.method.apply {
            val preview = VideoViewAttachFingerprint.classDef.fields.single { it.type == "Landroid/widget/ImageView;" }
            val afterShowTexture = VideoViewAttachFingerprint.instructionMatches.last().index + 1
            val free = getFreeRegisterProvider(afterShowTexture, 2)
            val view = free.getFreeRegister4Bit()
            val visibility = free.getFreeRegister4Bit()

            addInstructions(
                afterShowTexture,
                """
                    iget-object v$view, p0, ${preview.definingClass}->${preview.name}:${preview.type}
                    const/16 v$visibility, 0x8
                    invoke-virtual { v$view, v$visibility }, Landroid/widget/ImageView;->setVisibility(I)V
                """
            )
        }
    }
}

@Suppress("unused")
val alwaysUsePhoenixPatch = patch(
    name = "Always use Phoenix",
    description = "Always starts Phoenix, Discord's new native client, including on accounts without " +
            "access to it. This patch requires an arm64-v8a device."
) {
    compatibleWith(COMPATIBILITY_DISCORD)

    dependsOn(unlockPhoenixAccessPatch, skipInvalidBorderWidthPatch, hidePreviewOverPlayingVideoPatch)

    execute {
        RunsPhoenixFingerprint.method.returnEarly(true)
    }
}
