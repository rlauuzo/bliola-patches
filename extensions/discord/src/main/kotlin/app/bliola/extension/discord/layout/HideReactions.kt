// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.layout

import app.reseam.discord.phoenix.Messages
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.MessageReactionAdd
import app.reseam.discord.phoenix.gateway.MessageReactionAddMany

object HideReactions {
    @JvmStatic
    fun register() {
        Messages.edit { it.reactions = null }
        Gateway.drop(MessageReactionAdd)
        Gateway.drop(MessageReactionAddMany)
    }
}
