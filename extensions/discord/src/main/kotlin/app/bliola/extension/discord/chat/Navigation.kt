// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.chat

import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.ui.KeyedIds
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilitySelected
import java.util.concurrent.atomic.AtomicBoolean

/** The item of [items] Discord's navigation shows selected. Call [follow] when a feature registers, then read [id]. */
internal class Selected(private val items: KeyedIds) {
    @Volatile
    private var selected: String? = null
    private val following = AtomicBoolean()

    val id: String? get() = selected

    fun follow() {
        if (!following.compareAndSet(false, true)) return
        Phoenix.ungated {
            Views.edit(items) { shown -> if (accessibilitySelected == true) selected = shown else if (selected == shown) selected = null }
        }
    }
}

/** The open server, or null in direct messages. */
internal val OpenServer = Selected(KeyedIds("navigation.server:"))

internal val OpenChannel = Selected(KeyedIds("navigation.channel:"))
