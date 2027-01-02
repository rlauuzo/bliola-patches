// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.appearance

import app.bliola.patches.discord.misc.phoenix.EXTENSION_PACKAGE
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.resourceFile
import app.morphe.util.asSequence
import org.w3c.dom.Document
import org.w3c.dom.Element

private val BLURPLE = Regex("""(blurple|brand)_\d+""")

internal fun addBlurples() {
    val blurples = resourceFile("res/values/colors.xml").inputStream().use { blurples(document(it)) }
    Fingerprint(definingClass = "${EXTENSION_PACKAGE}appearance/WallpaperColors;", name = "blurples").method.addInstructions(
        0,
        """
            const-string v0, "${blurples.joinToString(" ") { it.toString(16) }}"
            return-object v0
        """
    )
}

/** The shades of blurple in Discord's [colors], as RGB. */
internal fun blurples(colors: Document): Set<Int> = colors.getElementsByTagName("color").asSequence()
    .map { it as Element }
    .filter { BLURPLE.matches(it.getAttribute("name")) }
    // Written as #AARRGGBB.
    .map { it.textContent.removePrefix("#").toLong(16).toInt() and 0xFFFFFF }
    .toSet()
    .also { check(it.isNotEmpty()) { "Discord's resources name no blurple" } }
