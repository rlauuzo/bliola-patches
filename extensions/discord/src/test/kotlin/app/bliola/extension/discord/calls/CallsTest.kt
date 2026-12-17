// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.calls

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Timing
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.BeforeClass

class CallsTest {
    /** Whether Java gets Phoenix's timer of [delay] ms. */
    private fun timerSet(delay: Long) = Host.invoke(FakeDiscord.phoenixCall(Timing.Set, Timing.Set(3, delay, null))) != null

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

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            callIdleSwitch = board.add("disableCallIdle", "Calls", "Disable call idle", "", default = false, Applies.AT_ONCE)
                .also(::disableCallIdle)
        }
    }
}
