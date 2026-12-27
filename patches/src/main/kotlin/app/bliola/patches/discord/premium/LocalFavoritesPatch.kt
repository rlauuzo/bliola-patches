// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.premium

import app.bliola.patches.discord.misc.phoenix.EXTENSION_PACKAGE
import app.bliola.patches.discord.misc.phoenix.guestRuntimeMethod
import app.bliola.patches.discord.misc.phoenix.phoenixBridgePatch
import app.bliola.patches.discord.shared.Constants.COMPATIBILITY_DISCORD
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.hex.hexPatch

private const val PHOENIX = "lib/arm64-v8a/libapp.so"

/**
 * Discord offers Nitro instead of adding a favorite once this count of favorite channels reaches 3. The count is 0 while
 * the favorites aren't loaded, and without the branch it always is.
 *
 * ```
 * 28 b9 8d 52  mov  w8, #0x6dc9
 * 08 68 68 38  ldrb w8, [x0, x8]
 * 1f 09 00 71  cmp  w8, #2
 * e1 00 00 54  b.ne (count them)  ->  nop
 * f3 03 1f aa  mov  x19, xzr
 * ```
 *
 * The limit is 200 for Nitro and 3 otherwise. Two places choose it by the Nitro type in w0, one for the list and one for
 * adding to it, and both now see Nitro's.
 *
 * ```
 * 08 1c 00 12  and  w8, w0, #0xff  ->  mov  w8, #3
 * 09 19 80 52  mov  w9, #200
 * 6a 00 80 52  mov  w10, #3
 * 1f 0d 00 71  cmp  w8, #3
 * ```
 */
private val raiseFavoritesLimitPatch = hexPatch(block = {
    "28 b9 8d 52 08 68 68 38 1f 09 00 71 e1 00 00 54 f3 03 1f aa" asPatternTo
            "28 b9 8d 52 08 68 68 38 1f 09 00 71 1f 20 03 d5 f3 03 1f aa" inFile PHOENIX
    "08 1c 00 12 09 19 80 52 6a 00 80 52 1f 0d 00 71 e0 23 00 91" asPatternTo
            "68 00 80 52 09 19 80 52 6a 00 80 52 1f 0d 00 71 e0 23 00 91" inFile PHOENIX
    "08 1c 00 12 09 19 80 52 6a 00 80 52 1f 0d 00 71 e0 03 14 aa" asPatternTo
            "68 00 80 52 09 19 80 52 6a 00 80 52 1f 0d 00 71 e0 03 14 aa" inFile PHOENIX
})

@Suppress("unused")
val localFavoritesPatch = patch(
    name = "Local favorites",
    description = "Lets you add up to 200 favorite channels without Nitro. New ones stay on this phone and aren't sent to " +
            "Discord.",
    // Opt-in, as it has no switch in the menu.
    default = false
) {
    compatibleWith(COMPATIBILITY_DISCORD)

    dependsOn(phoenixBridgePatch, raiseFavoritesLimitPatch)

    execute {
        guestRuntimeMethod("registerFeatures").method.addInstructions(
            0,
            "invoke-static { }, ${EXTENSION_PACKAGE}premium/LocalFavorites;->localFavorites()V"
        )
    }
}
