// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("Sharing")

package app.bliola.extension.discord.sharing

import android.content.Context
import android.util.Log
import app.bliola.extension.discord.settings.application
import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Link
import app.reseam.discord.phoenix.rest.GetChannel
import app.reseam.discord.phoenix.rest.Rest

private val login = LoginCopy(::storeLogin)
private val sharedChannel = SharedChannel(::openChannel)

fun fixSharing() {
    Host.on(Networking.Request) { request ->
        login.onRequest(request.url, request.headers)
        true
    }
    Gateway.on(Ready) {
        sharedChannel.onConnected()
        true
    }
}

/** The patch calls this for each request of React Native, which runs the share page. */
fun onReactNativeRequest(method: String, url: String) = sharedChannel.onRequest(method, url)

/** The patch calls this when the share page opens Discord. */
fun onShared() = sharedChannel.onLaunch()

// The share page reads the login here, where React Native keeps it when it runs the app.
private fun storeLogin(token: String?) {
    application.getSharedPreferences("FastCacheStore", Context.MODE_PRIVATE).edit()
        // Below this version, Discord first replaces the token with one from its older storage.
        .putInt("cache_version", 2)
        .putString("token", token?.let { "\"$it\"" })
        .apply()
}

private fun openChannel(id: String) {
    fun failed(error: Throwable) {
        Log.w("Bliola", "cannot open the channel shared to", error)
    }
    // Rest throws before Discord's first API request, and a throw would undo the other features' edits of Ready.
    runCatching { Rest.get(GetChannel, id) }.onFailure(::failed).getOrNull()?.whenComplete { response, error ->
        if (error != null) {
            failed(error)
        } else {
            Host.send(Link(url = "https://discord.com/channels/${response.body.guildId ?: "@me"}/$id", isColdStart = false))
        }
    }
}
