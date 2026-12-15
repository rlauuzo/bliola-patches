// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.privacy

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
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

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var analyticsSwitch: Switch
        private lateinit var typingSwitch: Switch
        private lateinit var readStateSwitch: Switch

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
        }
    }
}
