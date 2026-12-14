// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.layout

import app.bliola.extension.discord.phoenix.handleGatewayFrames
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.event.Ws
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.BeforeClass

class HideReactionsTest {
    /** The event as Discord queues it for Phoenix. */
    private fun frame(payload: String, rawLength: Long?): ByteArray {
        lateinit var frame: ByteArray
        Phoenix.connect(enqueue = { frame = it }, call = { })
        Host.send(Ws(id = 1, event = "binary", rawLength = rawLength, payload = payload.toByteArray()))
        return frame
    }

    private fun deliver(frame: ByteArray) = Host.deliver(frame).also { Host.delivered() }

    @Test
    fun `removes the reactions of a new message and keeps the rest`() {
        val message = """{"t":"MESSAGE_CREATE","s":1,"op":0,"d":{"id":"1","content":"hello","reactions":[{"count":1}]}}"""

        val delivered = assertNotNull(deliver(frame(message, rawLength = 40))).decodeToString()

        assertFalse("reactions" in delivered)
        assertContains(delivered, "hello")
    }

    @Test
    fun `drops reactions added later, alone or many at once`() {
        assertNull(deliver(frame("""{"t":"MESSAGE_REACTION_ADD","s":2,"op":0,"d":{}}""", rawLength = 40)))
        assertNull(deliver(frame("""{"t":"MESSAGE_REACTION_ADD_MANY","s":3,"op":0,"d":{}}""", rawLength = 40)))
    }

    @Test
    fun `passes on other events and frames Discord left compressed`() {
        val typing = frame("""{"t":"TYPING_START","s":4,"op":0,"d":{}}""", rawLength = 40)
        assertContentEquals(typing, deliver(typing))

        val compressed = frame("""{"t":"MESSAGE_REACTION_ADD","s":5,"op":0,"d":{}}""", rawLength = null)
        assertContentEquals(compressed, deliver(compressed))
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun install() {
            val names = Phoenix::class.java.getResource("/META-INF/phoenix/host-names.txt")!!.readText().lines()
            Phoenix.install(names.toTypedArray(), emptyArray())
            handleGatewayFrames()
            HideReactions.register()
        }
    }
}
