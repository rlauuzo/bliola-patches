// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.misc.phoenix

import app.bliola.patches.discord.shared.Constants.COMPATIBILITY_DISCORD
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_PACKAGE = "Lapp/bliola/extension/discord/"
private const val GUEST_RUNTIME = "${EXTENSION_PACKAGE}phoenix/GuestRuntime;"

private fun guestRuntimeMethod(name: String) = Fingerprint(definingClass = GUEST_RUNTIME, name = name)

/**
 * Feature patches depend on this and call [registerPhoenixFeature].
 */
val phoenixBridgePatch = patch {
    compatibleWith(COMPATIBILITY_DISCORD)

    dependsOn(alwaysUsePhoenixPatch)

    extendWith("extensions/discord.mpe")

    execute {
        listOf(
            "bridgeNames" to BridgeNamesFingerprint,
            "viewProps" to ViewPropsFingerprint
        ).forEach { (name, fingerprint) ->
            val table = fingerprint.instructionMatches.last().instruction.getReference<FieldReference>()

            guestRuntimeMethod(name).method.addInstructions(
                0,
                """
                    sget-object v0, $table
                    return-object v0
                """
            )
        }

        listOf(
            "nativeCreateLinked",
            "nativeCreateMapped",
            "nativeCreatePrecompiled",
            "nativeDestroy",
            "nativeDispatch"
        ).forEach { name ->
            Fingerprint(
                filters = listOf(
                    methodCall(definingClass = "Lcom/discord/nativeapp/leyline/bridge/WasmRuntime;", name = name)
                ),
                // The extension makes the real calls.
                custom = { _, classDef -> !classDef.type.startsWith(EXTENSION_PACKAGE) }
            ).matchAllMethodIndicesForEach { index ->
                val call = getInstruction(index)
                val signature = call.getReference<MethodReference>().toString().substringAfter("->")
                val registers = call.registersUsed

                replaceInstruction(
                    index,
                    if (call.opcode == Opcode.INVOKE_STATIC_RANGE) {
                        "invoke-static/range { v${registers.first()} .. v${registers.last()} }, $GUEST_RUNTIME->$signature"
                    } else {
                        "invoke-static { ${registers.joinToString { "v$it" }} }, $GUEST_RUNTIME->$signature"
                    }
                )
            }
        }
    }
}

/**
 * Runs the static `register()` of an extension class, given as `layout/HideGiftButton`, before Phoenix starts.
 */
internal fun registerPhoenixFeature(extensionClass: String) = guestRuntimeMethod("registerFeatures").method.addInstruction(
    0,
    "invoke-static { }, $EXTENSION_PACKAGE$extensionClass;->register()V"
)
