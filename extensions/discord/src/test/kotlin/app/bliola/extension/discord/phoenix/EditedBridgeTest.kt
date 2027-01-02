// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.bliola.extension.discord.appearance.ViewColors
import app.bliola.extension.discord.appearance.WALLPAPER
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.MediaTranscoder
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.background
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import com.discord.nativeapp.leyline.bridge.WasmRuntime
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.BeforeClass

class EditedBridgeTest {
    private class FakeBridge : WasmRuntime.Bridge {
        val invoked = mutableListOf<ByteArray>()
        val applied = mutableListOf<ByteArray>()

        override fun invoke(frame: ByteArray): ByteArray? {
            invoked += frame
            return null
        }

        override fun applyOps(ops: ByteArray, length: Int) {
            applied += if (ops.size == length) ops else ops.copyOf(length)
        }

        override fun log(level: Int, message: String) {}

        override fun turnFailed() {}
    }

    @Test
    fun `answers a call a feature takes and keeps it from Discord`() {
        val call = FakeDiscord.phoenixCall(MediaTranscoder.TempFiles, MediaTranscoder.TempFiles())
        val discord = FakeBridge()

        val reply = EditedBridge(discord).invoke(call)

        assertNotNull(reply)
        assertTrue(discord.invoked.isEmpty())
    }

    private val discord = FakeBridge()
    private val recoloring = EditedBridge(discord, ViewColors(FakeDiscord.VIEW_PROPS.toTypedArray(), WALLPAPER))

    private fun page(background: Long) = ViewBatch().create(1, "view", mapOf("background" to wire(background))).bytes()

    private val recolored = page(WALLPAPER.recolor(0xFF242429))

    @Test
    fun `gives Discord the phone's colors and the features Discord's`() {
        forgetViews()
        val batch = page(0xFF242429)

        recoloring.applyOps(batch, batch.size)

        assertContentEquals(recolored, discord.applied.single())
        assertEquals(0xFF242429, Views.all(view { }).single().background)
    }

    // Discord reuses the array, so it can hold an older batch's bytes past the length.
    @Test
    fun `gives the share page the phone's colors on a copy`() {
        val batch = page(0xFF242429)
        val array = batch + byteArrayOf(99, 99)
        val before = array.copyOf()

        onShareThread { recoloring.applyOps(array, batch.size) }

        assertContentEquals(recolored, discord.applied.single())
        assertContentEquals(before, array)
    }

    @Test
    fun `hands the share page's own array on while the switch is off`() {
        val batch = page(0xFF242429)

        onShareThread { EditedBridge(discord).applyOps(batch, batch.size) }

        assertSame(batch, discord.applied.single())
        assertContentEquals(page(0xFF242429), batch)
    }

    @Test
    fun `leaves Discord's colors while the switch is off`() {
        forgetViews()
        val batch = page(0xFF242429)

        EditedBridge(discord).applyOps(batch, batch.size)

        assertContentEquals(batch, discord.applied.single())
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun takeTempFiles() {
            FakeDiscord.install()
            // No feature uses this call, so taking it for the whole test run changes no other test.
            Host.take(MediaTranscoder.TempFiles) { true }
        }
    }
}
