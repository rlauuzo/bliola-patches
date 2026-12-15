// SPDX-FileCopyrightText: 2026 Reseam contributors <https://reseam.app>
// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.premium

import app.bliola.extension.discord.settings.Switch
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.gateway.UserUpdate
import app.reseam.discord.phoenix.rest.GetCurrentUser
import app.reseam.discord.phoenix.rest.Rest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

// Grants only the perk bits of the enabled features and leaves the premium type alone, so every other
// Nitro feature stays locked and shows no upsell.
internal object LocalNitro {
    const val STREAM_MID_QUALITY = 9
    const val STREAM_HIGH_QUALITY = 10
    const val CLIENT_THEMES = 17

    private class Grant(val switch: Switch, val perks: IntArray)

    private val grants = CopyOnWriteArrayList<Grant>()
    private val installed = AtomicBoolean()

    fun enableFor(switch: Switch, vararg perks: Int) {
        grants += Grant(switch, perks)
        if (!installed.compareAndSet(false, true)) return
        Phoenix.ungated {
            Gateway.edit(Ready) { it.json.optJSONObject("user")?.let(::grant) }
            Gateway.edit(UserUpdate) { grant(it.json) }
            Rest.onResponse(GetCurrentUser) { grant(it.body.json) }
        }
    }

    private fun grant(user: JSONObject) {
        val store = user.optJSONObject("perks") ?: return
        val words = store.optJSONArray("active_perks_bitmask") ?: return
        val config = store.optJSONObject("config_by_perk")
        for (grant in grants) {
            if (!grant.switch.enabled) continue
            for (perk in grant.perks) {
                val index = perk / 64
                while (words.length() <= index) words.put(0L)
                words.put(index, words.getLong(index) or (1L shl (perk % 64)))
                // A promotion can grant a perk limited to one option, which would keep the rest locked.
                config?.remove(perk.toString())
            }
        }
    }
}
