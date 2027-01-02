// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.reseam.discord.phoenix.gateway.Gateway
import app.reseam.discord.phoenix.gateway.GatewayEvent
import app.reseam.discord.phoenix.gateway.Ready
import app.reseam.discord.phoenix.gateway.Resumed
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.event.Ws
import app.reseam.discord.phoenix.json.DiscordObject
import org.json.JSONObject

// The gateway connection of the guest with the chats.
@Volatile
private var chatsSocket: Int? = null

/** Runs the handlers features add to [Gateway]. Gateway frames reach Phoenix as [Ws] events. */
internal fun handleGatewayFrames() {
    // Takers run before event handlers and can drop an event, but only a handler's edit is kept.
    // Each guest's frames come on its own thread.
    val edited = ThreadLocal<ByteArray?>()
    val socket = ThreadLocal<Int>()
    fun loggedIn() {
        if (!onSharePage.get()) chatsSocket = socket.get()
    }
    Gateway.edit(Ready) { loggedIn() }
    Gateway.edit(Resumed) { loggedIn() }
    Host.take(Ws) { ws ->
        socket.set(ws.id)
        // Discord gives the length before inflation only for frames it inflated itself.
        edited.set(Gateway.inbound(ws.event, ws.payload, inflated = ws.rawLength != null))
        edited.get() == null
    }
    Host.onEvent(Ws) { ws -> ws.payload = edited.get()!! }
}

/**
 * Has the chats get [payload] as if Discord's gateway sent it. Use this in place of [Gateway.dispatch], which keeps to the
 * connection of the last Ready, while Discord may have resumed on another or the share page may have opened its own.
 */
internal fun <T : DiscordObject> sendToChats(event: GatewayEvent<T>, payload: T) {
    val socket = checkNotNull(chatsSocket) { "Discord's gateway has not logged in yet" }
    val frame = JSONObject().put("t", event.name).put("s", JSONObject.NULL).put("op", 0).put("d", payload.json)
    Host.send(Ws(id = socket, event = "binary", payload = frame.toString().toByteArray()))
}
