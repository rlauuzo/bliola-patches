// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.appearance

import app.bliola.extension.discord.phoenix.EditedBridge
import app.bliola.extension.discord.phoenix.FakeDiscord
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Storage
import com.discord.nativeapp.leyline.bridge.WasmRuntime
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class WallpaperGradientTest {
    /** Discord's side of the bridge, which answers every call with what is saved. */
    private class SavedSettings(var json: String) : WasmRuntime.Bridge {
        override fun invoke(frame: ByteArray): ByteArray = answerTo(frame) + json.toByteArray()

        override fun applyOps(ops: ByteArray, length: Int) {}

        override fun log(level: Int, message: String) {}

        override fun turnFailed() {}
    }

    private val discord = SavedSettings(
        """{"local_theme":2,"local_gradient":5,"light_mode_gradient":null,"dark_mode_gradient":null,"local_custom":null,""" +
                """"light_mode_custom":null,"dark_mode_custom":{"colors":["#112233"],"gradient_angle":0,"base_mix":50},"font_scale_index":3}"""
    )

    private fun read(key: String = "device_settings"): String {
        val call = FakeDiscord.phoenixCall(Storage.Get, Storage.Get(key = key))
        val reply = assertNotNull(EditedBridge(discord).invoke(call))
        assertContentEquals(answerTo(call), reply.copyOf(call.size))
        return reply.decodeToString(call.size)
    }

    private fun save(settings: JSONObject): JSONObject {
        val call = Storage.Set(key = "device_settings", payload = settings.toString().toByteArray())
        Host.invoke(FakeDiscord.phoenixCall(Storage.Set, call))
        return JSONObject(written.decodeToString())
    }

    private fun JSONObject.values() = keys().asSequence().associateWith { get(it).toString() }

    @Test
    fun `shows the gradient in every theme and leaves the other settings`() {
        val shown = JSONObject(read())

        for (theme in listOf("local", "light_mode", "dark_mode")) {
            val custom = shown.getJSONObject("${theme}_custom")
            assertEquals("""["#0a63ff","#777296"]""", custom.getJSONArray("colors").toString())
            assertTrue(shown.isNull("${theme}_gradient"))
        }
        assertEquals(2, shown.getInt("local_theme"))
        assertEquals(3, shown.getInt("font_scale_index"))
    }

    private fun strengths() = JSONObject(read()).let { shown ->
        listOf("local", "light_mode", "dark_mode").map { shown.getJSONObject("${it}_custom").getInt("base_mix") }
    }

    @Test
    fun `colors the header more on a dark theme than on a light one`() {
        assertEquals(listOf(0, 0, 70), strengths())

        discord.json = discord.json.replace(""""local_theme":2""", """"local_theme":4""")
        assertEquals(listOf(70, 0, 70), strengths())
    }

    @Test
    fun `keeps its tints out of the wallpaper's greys`() = assertEquals(0xFF24232E, wallpaper.recolor(0xFF24232E))

    @Test
    fun `leaves what Discord saves under another name`() = assertEquals(discord.json, read("store_user"))

    @Test
    fun `leaves settings Discord has not saved yet`() {
        discord.json = ""

        assertEquals("", read())
    }

    @Test
    fun `saves a changed setting with the themes that were saved`() {
        val changed = JSONObject(read()).put("font_scale_index", 4)

        assertEquals(JSONObject(discord.json).put("font_scale_index", 4).values(), save(changed).values())
    }

    @Test
    fun `knows the gradient when Discord writes its colors another way`() {
        val rewritten = JSONObject(read().replace("#0a63ff", "0A63FF").replace("#777296", "777296"))

        assertEquals(JSONObject(discord.json).values(), save(rewritten).values())
    }

    @Test
    fun `saves a custom theme applied from a message`() {
        val applied = JSONObject("""{"colors":["#0a63ff","#445566"],"gradient_angle":160,"base_mix":0}""")
        val changed = JSONObject(read()).put("local_custom", applied)

        assertEquals(
            JSONObject(discord.json).put("local_custom", applied).put("local_gradient", JSONObject.NULL).values(),
            save(changed).values()
        )
    }

    @Test
    fun `saves a theme picked in Discord`() {
        val picked = JSONObject(read()).put("local_theme", 3).put("local_gradient", 7).put("local_custom", JSONObject.NULL)

        assertEquals(JSONObject(discord.json).put("local_theme", 3).put("local_gradient", 7).values(), save(picked).values())
    }

    companion object {
        private lateinit var written: ByteArray
        private val wallpaper = Wallpaper(listOf(0xFFFFFF, 0x000000), listOf(0xFFFFFF, 0x000000), emptyList())

        // A reply's header differs from its call's in the first byte, its kind, and in the size of its fields, here the call's own.
        private fun answerTo(call: ByteArray) = call.copyOf().also { it[0] = 2 }

        @BeforeClass
        @JvmStatic
        fun show() {
            FakeDiscord.install()
            showGradient(listOf(0x0A63FF, 0x777296), wallpaper)
            Host.on(Storage.Set) { call -> true.also { written = call.payload } }
        }
    }
}
