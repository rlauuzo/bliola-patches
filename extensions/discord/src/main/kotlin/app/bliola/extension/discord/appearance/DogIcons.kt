// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("DogIcons")

package app.bliola.extension.discord.appearance

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.application

/** The patch names the launcher entry of a dog icon as Discord's entry with this after it. */
private const val DOG = "Dog"

/** Every launcher entry of the app, also those Android has turned off. Empty where the dog icons cannot show. */
@Volatile
private var entries = emptySet<String>()

private lateinit var dogIcons: Switch

// An early feature, as Discord can look up its icon before Phoenix starts.
fun dogIcons(switch: Switch) {
    dogIcons = switch
    // The dog icons are adaptive icons, which Android 7 cannot draw.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        switch.unavailableReason = { "Needs Android 8." }
        switch.onWhileUnavailable = false
        return
    }
    entries = launcherEntries(PackageManager.MATCH_DISABLED_COMPONENTS).toSet()
    switch.onChange = ::showChosenIcon
    // Android keeps the shown icon when the app's data is cleared, while the switch goes back to off.
    showChosenIcon()
}

/** The patch passes every launcher entry Discord names through this, so Discord's icon settings act on the dog icons. */
fun launcherEntry(entry: String): String =
    if (entries.isEmpty()) entry else entryToShow(entry, entries, dogIcons.enabled)

/** The entry of [entries] for the icon of [entry], with the dog when [dogs] and that icon has one. */
internal fun entryToShow(entry: String, entries: Set<String>, dogs: Boolean): String {
    val discord = entry.removeSuffix(DOG)
    val dog = discord + DOG
    return if (dogs && dog in entries) dog else discord
}

private fun showChosenIcon() = launcherEntries(0).forEach { shown ->
    val wanted = launcherEntry(shown)
    if (wanted != shown) {
        // In this order, as without any entry the app would leave the launcher.
        setState(wanted, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        setState(shown, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
    }
}

private fun setState(entry: String, state: Int) = application.packageManager
    .setComponentEnabledSetting(ComponentName(application, entry), state, PackageManager.DONT_KILL_APP)

private fun launcherEntries(flags: Int): List<String> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(application.packageName)
    return application.packageManager.queryIntentActivities(launcher, flags).map { it.activityInfo.name }
}
