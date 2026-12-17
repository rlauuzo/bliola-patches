// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.calls

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Timing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class CallsTest {
    /** Whether Java gets Phoenix's timer of [delay] ms. */
    private fun timerSet(delay: Long) = Host.invoke(FakeDiscord.phoenixCall(Timing.Set, Timing.Set(3, delay, null))) != null

    private fun experiments(assignments: String) = """{"assignments":{"1":{"5":{"evaluation_id":"a","assignments":$assignments}}}}"""

    /** The video guard's assignment Phoenix gets for the unit of [experiments], or null. */
    private fun videoGuard(experiments: JSONObject): String? {
        val unit = experiments.getJSONObject("assignments").getJSONObject("1").getJSONObject("5").getJSONArray("assignments")
        return (0 until unit.length()).map { unit.getJSONArray(it) }.firstOrNull { it.getLong(0) == 3022613762 }?.toString()
    }

    private fun atLogin(assignments: String) =
        videoGuard(FakeDiscord.received("READY", """{"apex_experiments":${experiments(assignments)}}""").getJSONObject("apex_experiments"))

    private fun onFetch(assignments: String) =
        videoGuard(FakeDiscord.response("https://discord.com/api/v9/apex/experiments?surface=2", experiments(assignments)))

    @Test
    fun `assigns the video guard's allowing variant at login and on fetch, only while the switch is on`() {
        assertEquals("[3022613762,1,2,7,0]", atLogin("[[3022613762,1,2,7,0]]"))
        assertNull(onFetch("[[111,0,0,3]]"))

        board.set(regionVideoSwitch, true)
        try {
            assertEquals("[3022613762,0,2,7]", atLogin("[[3022613762,1,2,7,0]]"))
            assertEquals("[3022613762,0,0,0]", onFetch("[[111,0,0,3]]"))
        } finally {
            board.set(regionVideoSwitch, false)
        }
    }

    @Test
    fun `forgets a call whose end the last session missed when a new session starts`() {
        board.set(callIdleSwitch, true)
        try {
            FakeDiscord.received("CALL_CREATE", """{"channel_id":"6"}""")
            assertFalse(timerSet(180_000))
            FakeDiscord.received("READY", "{}")
            assertTrue(timerSet(180_000))
        } finally {
            board.set(callIdleSwitch, false)
        }
    }

    @Test
    fun `drops only the three minute timer, only during a call, from when the switch turns on`() {
        // The call starts with the switch off, and the switch turns on mid-call.
        FakeDiscord.received("CALL_CREATE", """{"channel_id":"5"}""")
        assertTrue(timerSet(180_000))
        board.set(callIdleSwitch, true)
        try {
            assertFalse(timerSet(180_000))
            assertTrue(timerSet(5_000))

            FakeDiscord.received("CALL_DELETE", """{"channel_id":"5"}""")
            assertTrue(timerSet(180_000))
        } finally {
            board.set(callIdleSwitch, false)
        }
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var callIdleSwitch: Switch
        private lateinit var regionVideoSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            callIdleSwitch = board.add("disableCallIdle", "Calls", "Disable call idle", "", default = false, Applies.AT_ONCE)
                .also(::disableCallIdle)
            // At once, unlike the patch, so the switch can turn off again for the other tests.
            regionVideoSwitch = board.add("allowRegionBlockedVideo", "Calls", "Allow region-blocked video", "", default = false, Applies.AT_ONCE)
                .also(::allowRegionBlockedVideo)
        }
    }
}
