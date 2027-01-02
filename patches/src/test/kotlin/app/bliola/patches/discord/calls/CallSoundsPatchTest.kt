// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.patches.discord.calls

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFailsWith

class CallSoundsPatchTest {
    @Test
    fun `a download that was cut off fails`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                server.accept().use {
                    it.getInputStream().bufferedReader().lineSequence().first(String::isEmpty)
                    val response = "HTTP/1.1 200 OK\r\nContent-Length: 10\r\nConnection: close\r\n\r\nshort"
                    it.getOutputStream().write(response.toByteArray())
                }
            }
            assertFailsWith<IOException> { download("http://${server.inetAddress.hostAddress}:${server.localPort}/") }
        }
    }
}
