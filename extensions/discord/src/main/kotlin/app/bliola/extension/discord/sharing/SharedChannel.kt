// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.sharing

private val MESSAGES = Regex("/channels/(\\d+)/messages$")

/**
 * Takes the channel from the message the share page sends, and [open]s it once the page opens Discord and
 * Phoenix is connected.
 */
internal class SharedChannel(private val open: (String) -> Unit) {
    private var sent: String? = null
    private var waiting: String? = null
    private var connected = false

    @Synchronized
    fun onRequest(method: String, url: String) {
        if (method == "POST") MESSAGES.find(url)?.let { sent = it.groupValues[1] }
    }

    @Synchronized
    fun onLaunch() {
        waiting = sent
        sent = null
        openWaiting()
    }

    @Synchronized
    fun onConnected() {
        connected = true
        openWaiting()
    }

    private fun openWaiting() {
        if (!connected) return
        waiting?.let(open)
        waiting = null
    }
}
