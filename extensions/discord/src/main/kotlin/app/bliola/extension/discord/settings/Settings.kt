// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Settings")

package app.bliola.extension.discord.settings

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import app.reseam.discord.phoenix.ui.Views

private lateinit var preferences: SharedPreferences

private val board = SwitchBoard(
    read = { key -> if (preferences.contains(key)) preferences.getBoolean(key, false) else null },
    write = { key, on -> preferences.edit().putBoolean(key, on).apply() },
    refresh = Views::refresh
)

/** The settings patch calls this when Discord starts Phoenix, before any feature runs. */
fun attach(app: Application) {
    preferences = app.getSharedPreferences("bliola", Context.MODE_PRIVATE)
}

/** A switch patch calls this in registerFeatures, then passes the switch to its feature. */
fun addSwitch(key: String, label: String, description: String, default: Boolean, applies: Applies) =
    board.add(key, label, description, default, applies)
