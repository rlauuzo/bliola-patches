// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.privacy

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.WebSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class PrivacyTest {
    @Test
    fun `blocks analytics and metrics posts with 204 and passes other requests through`() {
        listOf(
            "https://discord.com/api/v9/science?v=1",
            "https://discord.com/api/v9/science/",
            "https://discord.com/api/v9/metrics/v2"
        ).forEach { url ->
            val blocked = FakeDiscord.request("POST", url, """{"events":[]}""")
            assertFalse(blocked.forwarded, "Expected $url to be blocked")
            val reply = assertNotNull(blocked.reply)
            assertEquals(204, reply.status)
            assertEquals(0, reply.payload.size)
        }

        val getScience = FakeDiscord.request("GET", "https://discord.com/api/v9/science")
        assertTrue(getScience.forwarded)
        assertNull(getScience.reply)

        assertFalse(isAnalyticsUrl("https://discord.com/api/v9/science?bad=%zz"))
        assertFalse(isAnalyticsUrl("mailto:test@example.com"))

        val otherPost = FakeDiscord.request("POST", "https://discord.com/api/v9/channels/1/messages", """{"content":"hi"}""")
        assertTrue(otherPost.forwarded)
        assertNull(otherPost.reply)
    }

    @Test
    fun `stops blocking analytics as soon as its switch turns off`() {
        board.set(analyticsSwitch, false)
        try {
            val result = FakeDiscord.request("POST", "https://discord.com/api/v9/science")
            assertTrue(result.forwarded)
            assertNull(result.reply)
        } finally {
            board.set(analyticsSwitch, true)
        }
    }

    @Test
    fun `hides typing indicator with empty 204 when enabled and forwards when off`() {
        val off = FakeDiscord.request("POST", "https://discord.com/api/v9/channels/123/typing")
        assertTrue(off.forwarded)
        assertNull(off.reply)

        board.set(typingSwitch, true)
        try {
            val on = FakeDiscord.request("POST", "https://discord.com/api/v9/channels/123/typing")
            assertFalse(on.forwarded)
            val reply = assertNotNull(on.reply)
            assertEquals(204, reply.status)
            assertEquals(0, reply.payload.size)
        } finally {
            board.set(typingSwitch, false)
        }
    }

    @Test
    fun `keeps all read-state routes local when enabled and forwards when off`() {
        val tokenRoutes = listOf(
            "https://discord.com/api/v9/channels/123/messages/456/ack",
            "https://discord.com/api/v9/guilds/123/ack/1/456",
            "https://discord.com/api/v9/users/@me/2/456/ack"
        )
        val noContentRoutes = listOf(
            "https://discord.com/api/v9/read-states/ack-bulk",
            "https://discord.com/api/v9/guilds/123/ack",
            "https://discord.com/api/v9/channels/123/pins/ack"
        )

        (tokenRoutes + noContentRoutes).forEach { url ->
            assertTrue(FakeDiscord.request("POST", url, "{}").forwarded, "Expected $url forwarded when off")
        }

        board.set(readStateSwitch, true)
        try {
            tokenRoutes.forEach { url ->
                val result = FakeDiscord.request("POST", url, """{"token":null}""")
                assertFalse(result.forwarded, "Expected $url blocked when on")
                val reply = assertNotNull(result.reply)
                assertEquals(200, reply.status)
                assertTrue(JSONObject(reply.payload.decodeToString()).isNull("token"))
            }

            noContentRoutes.forEach { url ->
                val result = FakeDiscord.request("POST", url, "{}")
                assertFalse(result.forwarded, "Expected $url blocked when on")
                val reply = assertNotNull(result.reply)
                assertEquals(204, reply.status)
                assertEquals(0, reply.payload.size)
            }
        } finally {
            board.set(readStateSwitch, false)
        }
    }

    @Test
    fun `empties crash reporting DSN only when crash reports are blocked`() {
        val dsn = "https://abc@sentry.example.com/1"
        assertEquals("", filterCrashDsn(dsn, blocked = true))
        assertEquals("", filterCrashDsn(null, blocked = true))
        assertEquals(dsn, filterCrashDsn(dsn, blocked = false))
        assertNull(filterCrashDsn(null, blocked = false))
    }

    @Test
    fun `cleans tracking parameters from links to known sites`() {
        assertEquals("https://youtu.be/abc", cleanLinks("https://youtu.be/abc?si=XYZ"))
        assertEquals(
            "watch https://www.youtube.com/watch?v=abc&t=10 now",
            cleanLinks("watch https://www.youtube.com/watch?v=abc&si=x&utm_source=y&t=10 now")
        )
        assertEquals("see (https://x.com/a/status/1).", cleanLinks("see (https://x.com/a/status/1?s=20&t=abc)."))
        assertEquals("https://www.reddit.com/r/a#top", cleanLinks("https://www.reddit.com/r/a?share_id=1&%75tm_medium=2#top"))
        assertEquals(
            "https://youtu.be/a https://www.instagram.com/p/b/",
            cleanLinks("https://youtu.be/a?feature=shared https://www.instagram.com/p/b/?igsh=c")
        )
    }

    @Test
    fun `leaves signed links, other sites and plain text unchanged`() {
        listOf(
            "https://www.instagram.com/p/x?igsh=1&signature=abc",
            "https://x.com/a?s=20&X-Amz-Credential=key",
            "https://youtu.be/a?si=1&token=t",
            "https://example.com/?utm_source=x&fbclid=y",
            "https://www.youtube.com/watch?v=abc",
            "no link here"
        ).forEach { assertEquals(it, cleanLinks(it)) }
    }

    @Test
    fun `keeps the picked status when Discord goes idle in the background`() {
        val wentIdle = """{"op":3,"d":{"status":"idle","since":1700000000000,"activities":[],"afk":true}}"""
        assertEquals(wentIdle, sent(wentIdle), "Expected no edit while off")

        board.set(idleSwitch, true)
        try {
            FakeDiscord.received(
                "READY",
                """{"session_id":"b","sessions":[{"session_id":"a","status":"online"},{"session_id":"b","status":"dnd"}]}"""
            )
            assertPresence("dnd", afk = true, sent(wentIdle))

            sent("""{"op":3,"d":{"status":"online","since":0,"activities":[],"afk":false}}""")
            assertPresence("online", afk = true, sent(wentIdle))

            val pickedIdle = """{"op":3,"d":{"status":"idle","since":0,"activities":[],"afk":false}}"""
            assertEquals(pickedIdle, sent(pickedIdle))
            assertPresence("idle", afk = true, sent(wentIdle))

            listOf(
                """{"op":3,"d":{"t":1700000000000,"seq_ack":4}}""",
                """{"op":3,"d":1700000000000}""",
                """{"op":1,"d":12}"""
            ).forEach { assertEquals(it, sent(it), "Expected $it unchanged") }
        } finally {
            board.set(idleSwitch, false)
        }
    }

    @Test
    fun `keeps a status picked while the switch was off`() {
        sent("""{"op":3,"d":{"status":"dnd","since":0,"activities":[],"afk":false}}""")
        board.set(idleSwitch, true)
        try {
            assertPresence("dnd", afk = true, sent("""{"op":3,"d":{"status":"idle","since":1700000000000,"activities":[],"afk":true}}"""))
        } finally {
            board.set(idleSwitch, false)
        }
    }

    /** The text Discord's socket gets when Phoenix sends [frame]. */
    private fun sent(frame: String): String {
        val call = FakeDiscord.phoenixCall(WebSocket.SendText, WebSocket.SendText(1, frame.toByteArray()))
        val text = assertNotNull(Host.invoke(call)).decodeToString()
        return text.substring(text.indexOf('{'))
    }

    private fun assertPresence(status: String, afk: Boolean, frame: String) {
        val presence = JSONObject(frame).getJSONObject("d")
        assertEquals(status, presence.getString("status"))
        assertEquals(0L, presence.getLong("since"))
        assertEquals(afk, presence.getBoolean("afk"))
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var analyticsSwitch: Switch
        private lateinit var typingSwitch: Switch
        private lateinit var readStateSwitch: Switch
        private lateinit var idleSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            analyticsSwitch = board.add("blockAnalytics", "Privacy", "Block analytics", "", default = true, Applies.AT_ONCE)
                .also(::blockAnalytics)
            typingSwitch = board.add("hideTypingIndicator", "Privacy", "Hide typing indicator", "", default = false, Applies.AT_ONCE)
                .also(::hideTypingIndicator)
            readStateSwitch = board.add("localReadState", "Privacy", "Local read state", "", default = false, Applies.AT_ONCE)
                .also(::localReadState)
            idleSwitch = board.add("disableIdleStatus", "Privacy", "Disable idle status", "", default = false, Applies.AT_ONCE)
                .also(::disableIdleStatus)
        }
    }
}
