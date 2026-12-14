// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.layout

import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view

object HideGiftButton {
    @JvmStatic
    fun register() = Views.hide(view { accessibilityId("composer.gift") })
}
