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
import java.util.concurrent.ConcurrentHashMap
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
    private val serverGranted = ConcurrentHashMap.newKeySet<Int>()
    private val perksKnown = AtomicBoolean()
    private val installed = AtomicBoolean()

    /** Whether Discord's server perks have been observed and [perk] is NOT natively granted by Discord. */
    fun isLocallyGranted(perk: Int): Boolean = perksKnown.get() && perk !in serverGranted

    fun enableFor(switch: Switch, vararg perks: Int) {
        grants += Grant(switch, perks)
        if (!installed.compareAndSet(false, true)) return
        Phoenix.ungated {
            Gateway.edit(Ready) { ready ->
                perksKnown.set(false)
                serverGranted.clear()
                ready.json.optJSONObject("user")?.let(::grant)
            }
            Gateway.edit(UserUpdate) { grant(it.json) }
            Rest.onResponse(GetCurrentUser) { grant(it.body.json) }
        }
    }

    private fun grant(user: JSONObject) {
        val store = user.optJSONObject("perks") ?: return
        val words = store.optJSONArray("active_perks_bitmask") ?: return
        val config = store.optJSONObject("config_by_perk")
        for (grant in grants) {
            for (perk in grant.perks) {
                val index = perk / 64
                val mask = 1L shl (perk % 64)
                val serverHas = index < words.length() && (words.getLong(index) and mask) != 0L &&
                        config?.has(perk.toString()) != true
                if (serverHas) serverGranted += perk else serverGranted -= perk
                if (!grant.switch.enabled) continue
                while (words.length() <= index) words.put(0L)
                words.put(index, words.getLong(index) or mask)
                // A promotion can grant a perk limited to one option, which would keep the rest locked.
                config?.remove(perk.toString())
            }
        }
        perksKnown.set(true)
    }
}
