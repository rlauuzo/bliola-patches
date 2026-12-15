// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.misc.phoenix

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addFreeRegisters
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources

private const val SETTINGS = "${EXTENSION_PACKAGE}settings/Settings;"
private const val SWITCH = "${EXTENSION_PACKAGE}settings/Switch;"
private const val APPLIES = "${EXTENSION_PACKAGE}settings/Applies;"

/** When a switch's change shows. The extension's `settings/Applies` has the same constants. */
internal enum class Applies { AT_ONCE, AFTER_RESTART }

/** Keeps the switches of the features that have one and adds the menu. Each switch patch depends on it. */
internal val settingsPatch = patch {
    dependsOn(phoenixBridgePatch)

    execute {
        copyResources("settings", ResourceGroup("drawable", "ic_bliola.xml", "ic_bliola_restart.xml"))

        // registerFeatures takes nothing, and each call added to it sets the registers it reads, so v0 to v4
        // are free at its start.
        val (registerFeatures) = guestRuntimeMethod("registerFeatures").method.addFreeRegisters(5)
        registerFeatures.addInstruction(0, "invoke-static { }, $SETTINGS->addEntry()V")

        StartPhoenixFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $SETTINGS->attach(Landroid/app/Application;)V"
        )
    }
}

/** The instructions for registerFeatures that add the switch of [feature] and pass it to [feature]. */
internal fun switchedFeatureCall(feature: String, label: String, description: String, default: Boolean, applies: Applies) =
    """
        const-string v0, "${feature.substringAfter("->").smaliEscaped()}"
        const-string v1, "${label.smaliEscaped()}"
        const-string v2, "${description.smaliEscaped()}"
        const/4 v3, ${if (default) "0x1" else "0x0"}
        sget-object v4, $APPLIES->${applies.name}:$APPLIES
        invoke-static/range { v0 .. v4 }, $SETTINGS->addSwitch(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Z$APPLIES)$SWITCH
        move-result-object v0
        invoke-static { v0 }, $EXTENSION_PACKAGE$feature($SWITCH)V
    """

private fun String.smaliEscaped() = replace("\\", "\\\\").replace("\"", "\\\"")
