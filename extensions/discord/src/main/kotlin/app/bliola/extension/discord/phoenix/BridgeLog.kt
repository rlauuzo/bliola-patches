// SPDX-License-Identifier: AGPL-3.0-or-later

@file:JvmName("BridgeLog")

package app.bliola.extension.discord.phoenix

import android.util.Log
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Ws
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.view

private const val TAG = "BliolaPhoenix"
private const val MAX_VALUE_LENGTH = 400

/** Logs Phoenix's requests, gateway events and every view it builds, to find what a feature can match. */
fun logBridge() {
    Host.on(Networking.Request) { request ->
        Log.d(TAG, "request ${request.method} ${request.url}")
        true
    }
    Host.onEvent(Ws) { ws ->
        Log.d(TAG, "ws ${ws.event} ${ws.payload.decodeToString().take(MAX_VALUE_LENGTH)}")
    }
    Views.edit(view { }) {
        Log.d(TAG, "view $id $kind parent=${parent?.id} ${props.mapValues { it.value.toString().take(MAX_VALUE_LENGTH) }}")
    }
}
