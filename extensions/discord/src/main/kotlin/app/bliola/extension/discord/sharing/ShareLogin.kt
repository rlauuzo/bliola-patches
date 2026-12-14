// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("ShareLogin")

package app.bliola.extension.discord.sharing

import android.app.Application
import android.content.Context
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking

private lateinit var application: Application

/** The patch calls this when Discord starts Phoenix, before any feature runs. */
fun setApplication(app: Application) {
    application = app
}

/** Keeps Phoenix's login where Discord's share page reads it, as React Native does when it runs the app. */
fun copyLoginForSharing() {
    val login = LoginCopy(::storeLogin)
    Host.on(Networking.Request) { request ->
        login.onRequest(request.url, request.headers)
        true
    }
}

private fun storeLogin(token: String?) {
    application.getSharedPreferences("FastCacheStore", Context.MODE_PRIVATE).edit()
        // Below this version, Discord first replaces the token with one from its older storage.
        .putInt("cache_version", 2)
        .putString("token", token?.let { "\"$it\"" })
        .apply()
}

/** Follows the account Phoenix sends its requests as, and [store]s its token, or null once it logs out. */
internal class LoginCopy(private val store: (String?) -> Unit) {
    private var stored: String? = null
    private var loggedOut: String? = null

    @Synchronized
    fun onRequest(url: String, headers: List<Pair<String, String>>) {
        if (!url.startsWith("https://discord.com/api/")) return
        // A value with a scheme, such as Bearer, is an app's token and not the account's.
        val token = headers.firstOrNull { it.first.equals("Authorization", ignoreCase = true) }?.second?.takeIf { ' ' !in it } ?: return
        if (url.endsWith("/auth/logout")) {
            loggedOut = token
            stored = null
            store(null)
        } else if (token != stored && token != loggedOut) {
            stored = token
            store(token)
        }
    }
}
