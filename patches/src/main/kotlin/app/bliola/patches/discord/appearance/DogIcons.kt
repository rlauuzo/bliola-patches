// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.appearance

import app.bliola.patches.discord.misc.phoenix.EXTENSION_PACKAGE
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.resourceFile
import app.morphe.util.ResourceGroup
import app.morphe.util.asSequence
import app.morphe.util.copyResources
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val WHITE_DOG = "@drawable/ic_bliola_launcher_foreground"

/** The full name of the launcher entry that shows an app icon, given the end of its name. */
private object LauncherEntryFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = listOf("Ljava/lang/String;", "Z"),
    strings = listOf("com.discord.main.", "com.discord.nativeapp."),
    filters = listOf(opcode(Opcode.RETURN_OBJECT))
)

/** The dog version of the icon that [entry] shows, on Discord's own [background] unless the icon has Bliola's color. */
internal class DogIcon(val entry: String, val name: String, val background: String, val foreground: String)

private fun ownDog(entry: String, name: String, background: String) =
    DogIcon(entry, name, background, "@mipmap/ic_dog_${name}_foreground")

// The artwork's source is .github/assets/bliola-app-icons.svg.
internal val DOG_ICONS = listOf(
    DogIcon("MainDefault", "default", "@drawable/ic_bliola_launcher_background", WHITE_DOG),
    DogIcon("MainBrandDark", "brand_dark", "@color/brand_dark_background", WHITE_DOG),
    ownDog("MainBrandInverted", "brand_inverted", "@color/brand_inverted_background"),
    ownDog("MainMatteDark", "matte_dark", "@color/matte_dark_background"),
    ownDog("MainMatteLight", "matte_light", "@color/matte_light_background"),
    ownDog("MainCherryBlossom", "cherry_blossom", "@mipmap/cherry_blossom_background"),
    ownDog("MainGalaxy", "galaxy", "@mipmap/galaxy_background")
)

/** Adds the [DOG_ICONS] with a launcher entry each, and lets the extension's `DogIcons` choose which entry Discord uses. */
internal fun addDogIcons() {
    copyResources(
        "branding",
        ResourceGroup("drawable", "ic_bliola_launcher_background.xml", "ic_bliola_launcher_foreground.xml")
    )
    copyResources(
        "dogicons",
        ResourceGroup(
            "mipmap-xxxhdpi",
            *DOG_ICONS.filter { it.foreground != WHITE_DOG }.map { "ic_dog_${it.name}_foreground.webp" }.toTypedArray()
        )
    )
    DOG_ICONS.forEach { icon ->
        resourceFile("res/drawable-anydpi-v26/ic_dog_${icon.name}.xml", copy = false).apply {
            parentFile.mkdirs()
            writeText(
                """
                    <?xml version="1.0" encoding="utf-8"?>
                    <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
                        <background android:drawable="${icon.background}" />
                        <foreground android:drawable="${icon.foreground}" />
                    </adaptive-icon>
                """.trimIndent()
            )
        }
    }
    document("AndroidManifest.xml").use(::addDogEntries)

    LauncherEntryFingerprint.method.apply {
        val index = LauncherEntryFingerprint.instructionMatches.last().index
        val entry = getInstruction<OneRegisterInstruction>(index).registerA
        addInstructions(
            index,
            """
                invoke-static { v$entry }, ${EXTENSION_PACKAGE}appearance/DogIcons;->launcherEntry(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v$entry
            """
        )
    }
}

/** Adds a copy of the launcher entry of each of the [DOG_ICONS], off until the extension turns it on. */
internal fun addDogEntries(manifest: Document) {
    val entries = manifest.getElementsByTagName("activity-alias").asSequence().map { it as Element }
        .associateBy { it.getAttribute("android:name") }
    DOG_ICONS.forEach { icon ->
        val entry = entries.getValue("com.discord.main.${icon.entry}")
        val dog = entry.cloneNode(true) as Element
        dog.setAttribute("android:name", "com.discord.main.${icon.entry}Dog")
        dog.setAttribute("android:enabled", "false")
        dog.setAttribute("android:icon", "@drawable/ic_dog_${icon.name}")
        dog.setAttribute("android:roundIcon", "@drawable/ic_dog_${icon.name}")
        entry.parentNode.insertBefore(dog, entry.nextSibling)
    }
}
