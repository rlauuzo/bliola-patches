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

@Volatile
private var entries = emptySet<String>()

@Volatile
private var dogIcons: Switch? = null

// An early feature, as Discord can look up its icon before Phoenix starts.
fun dogIcons(switch: Switch) {
    // The dog icons are adaptive icons, which Android 7 cannot draw.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        switch.unavailableReason = { "Needs Android 8." }
        switch.onWhileUnavailable = false
        return
    }
    entries = launcherEntries(PackageManager.MATCH_DISABLED_COMPONENTS).toSet()
    dogIcons = switch
    switch.onChange = ::showChosenIcon
    // Android keeps the shown icon when the app's data is cleared, while the switch goes back to off.
    showChosenIcon()
}

/** The patch passes every launcher entry Phoenix names through this, so its icon settings act on the dog icons. */
fun launcherEntry(entry: String): String = entryToShow(entry, entries, dogIcons?.enabled == true)

/** The entry to show in place of [entry], which is its dog's when [dogs] and [entries] has one, or else Discord's. */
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
