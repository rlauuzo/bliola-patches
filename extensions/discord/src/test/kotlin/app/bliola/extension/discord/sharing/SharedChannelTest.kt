// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.sharing

import kotlin.test.Test
import kotlin.test.assertEquals

class SharedChannelTest {
    private val opened = mutableListOf<String>()
    private val channel = SharedChannel(opened::add)

    private fun share(id: String) {
        channel.onRequest("POST", "https://discord.com/api/v9/channels/$id/attachments")
        channel.onRequest("POST", "https://discord.com/api/v9/channels/$id/messages")
        channel.onLaunch()
    }

    @Test
    fun `opens each channel shared to`() {
        channel.onConnected()

        share("1")
        share("2")

        assertEquals(listOf("1", "2"), opened)
    }

    @Test
    fun `waits for Phoenix to connect, and opens the channel once`() {
        share("1")
        assertEquals(emptyList(), opened)

        channel.onConnected()
        channel.onConnected()

        assertEquals(listOf("1"), opened)
    }

    @Test
    fun `opens nothing when no message was sent`() {
        channel.onConnected()

        channel.onRequest("GET", "https://discord.com/api/v9/channels/1/messages")
        channel.onLaunch()

        assertEquals(emptyList(), opened)
    }
}
