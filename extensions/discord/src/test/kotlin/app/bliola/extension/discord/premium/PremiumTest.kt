// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.premium

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.string
import app.reseam.discord.phoenix.wire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.BeforeClass

class PremiumTest {
    private val expectedPerkBits =
        (1L shl LocalNitro.CLIENT_THEMES) or
                (1L shl LocalNitro.STREAM_MID_QUALITY) or
                (1L shl LocalNitro.STREAM_HIGH_QUALITY)

    @Test
    fun `grants theme and stream quality perks on Ready, UserUpdate, and GetCurrentUser without touching premium type`() {
        val ready = FakeDiscord.received(
            "READY",
            """{"user":{"id":"1","premium_type":0,"perks":{"active_perks_bitmask":[5],"config_by_perk":{"17":{"limited":true},"9":{"cap":720},"2":{"keep":true}}}}}"""
        )
        val readyUser = ready.getJSONObject("user")
        assertEquals(0, readyUser.getInt("premium_type"))
        val readyPerks = readyUser.getJSONObject("perks")
        assertEquals(5L or expectedPerkBits, readyPerks.getJSONArray("active_perks_bitmask").getLong(0))
        assertFalse(readyPerks.getJSONObject("config_by_perk").has("17"))
        assertFalse(readyPerks.getJSONObject("config_by_perk").has("9"))
        assertTrue(readyPerks.getJSONObject("config_by_perk").has("2"))

        val updated = FakeDiscord.received(
            "USER_UPDATE",
            """{"id":"1","perks":{"active_perks_bitmask":[]}}"""
        )
        assertEquals(expectedPerkBits, updated.getJSONObject("perks").getJSONArray("active_perks_bitmask").getLong(0))

        val fetched = FakeDiscord.response(
            "https://discord.com/api/v9/users/@me",
            """{"id":"1","perks":{"active_perks_bitmask":[0],"config_by_perk":{"17":{}}}}"""
        )
        assertEquals(expectedPerkBits, fetched.getJSONObject("perks").getJSONArray("active_perks_bitmask").getLong(0))
        assertFalse(fetched.getJSONObject("perks").getJSONObject("config_by_perk").has("17"))
    }

    @Test
    fun `leaves users without perks intact and keeps launch value until restart`() {
        val noPerks = FakeDiscord.received("USER_UPDATE", """{"id":"1","username":"alice"}""")
        assertFalse(noPerks.has("perks"))
        assertEquals("alice", noPerks.getString("username"))

        board.set(themesSwitch, false)
        try {
            val stillGranted = FakeDiscord.received("USER_UPDATE", """{"id":"1","perks":{"active_perks_bitmask":[0]}}""")
            assertEquals(expectedPerkBits, stillGranted.getJSONObject("perks").getJSONArray("active_perks_bitmask").getLong(0))
        } finally {
            board.set(themesSwitch, true)
        }
    }

    @Test
    fun `remembers the real current app icon and tells Phoenix the default icon is set`() {
        AppIcons.chosen = null
        var rewritten: WireValue? = null

        AppIcons.onCurrentReply(wire("InRainbowsIcon")) { rewritten = it }

        assertEquals("InRainbowsIcon", AppIcons.chosen)
        assertEquals(DEFAULT_ICON, rewritten?.string())
    }

    @Test
    fun `ignores missing or non-string id in AppIcon Current reply without crashing`() {
        AppIcons.chosen = null
        AppIcons.confirmed = null
        var rewritten: WireValue? = null

        AppIcons.onCurrentReply(null) { rewritten = it }
        assertNull(AppIcons.chosen)
        assertNull(rewritten)

        AppIcons.onCurrentReply(WireValue.Null) { rewritten = it }
        assertNull(AppIcons.chosen)
        assertNull(rewritten)
    }

    @Test
    fun `rolls back to the last confirmed app icon when overlapping icon requests fail`() {
        AppIcons.chosen = null
        AppIcons.confirmed = null
        AppIcons.onCurrentReply(wire("AppIcon")) { }

        lateinit var finishB: (String?) -> Unit
        lateinit var finishC: (String?) -> Unit
        var refreshes = 0

        AppIcons.select("IconB", refresh = { refreshes++ }) { finishB = it }
        AppIcons.select("IconC", refresh = { refreshes++ }) { finishC = it }
        assertEquals("IconC", AppIcons.chosen)

        // B fails first: C is still the latest selection, so no rollback yet.
        finishB("missing B")
        assertEquals("IconC", AppIcons.chosen)
        assertEquals(2, refreshes)

        // C then fails: rolls back to the last confirmed icon (AppIcon), not the unconfirmed IconB.
        finishC("missing C")
        assertEquals("AppIcon", AppIcons.chosen)
        assertEquals(3, refreshes)

        // If an earlier icon succeeded before a later one failed, rollback restores that confirmed icon.
        AppIcons.select("IconB", refresh = { refreshes++ }) { finishB = it }
        AppIcons.select("IconC", refresh = { refreshes++ }) { finishC = it }
        finishB(null)
        finishC("missing C")
        assertEquals("IconB", AppIcons.chosen)
        assertEquals("IconB", AppIcons.confirmed)

        // Out-of-order completion: starting at IconB, select C then D; D fails first, then C succeeds -> radio lands on C.
        lateinit var finishD: (String?) -> Unit
        val refreshesBefore = refreshes
        AppIcons.select("IconC", refresh = { refreshes++ }) { finishC = it }
        AppIcons.select("IconD", refresh = { refreshes++ }) { finishD = it }
        finishD("missing D")
        assertEquals("IconC", AppIcons.chosen)
        assertEquals(refreshesBefore + 3, refreshes)
        finishC(null)
        assertEquals("IconC", AppIcons.chosen)
        assertEquals("IconC", AppIcons.confirmed)

        // Out-of-order completion where newer D succeeds before older C finishes -> stays on D.
        AppIcons.select("IconE", refresh = { refreshes++ }) { finishC = it }
        AppIcons.select("IconF", refresh = { refreshes++ }) { finishD = it }
        finishD(null)
        assertEquals("IconF", AppIcons.chosen)
        assertEquals("IconF", AppIcons.confirmed)
        finishC(null)
        assertEquals("IconF", AppIcons.chosen)
        assertEquals("IconF", AppIcons.confirmed)
    }

    @Test
    fun `formats static and animated freemoji markdown links`() {
        assertEquals(
            "[blob](https://cdn.discordapp.com/emojis/123.webp?size=48&name=blob)",
            formatFreemoji("123", "blob", animated = false)
        )
        assertEquals(
            "[party dog](https://cdn.discordapp.com/emojis/456.webp?size=48&name=party+dog&animated=true)",
            formatFreemoji("456", "party dog", animated = true)
        )
    }

    @Test
    fun `formats png, gif, and webp sticker links and skips lottie or missing URIs`() {
        assertEquals(
            "[wave](https://media.discordapp.net/stickers/789.png?size=256)",
            formatStickerLink("wave", "https://media.discordapp.net/stickers/789.png?size=160&passthrough=false")
        )
        assertEquals(
            "[spin](https://media.discordapp.net/stickers/789.gif?size=256)",
            formatStickerLink("spin", "https://media.discordapp.net/stickers/789.gif?size=160")
        )
        assertEquals(
            "[hi](https://media.discordapp.net/stickers/789.webp?size=256)",
            formatStickerLink("hi", "https://media.discordapp.net/stickers/789.webp?size=160")
        )
        assertEquals(
            """[\[wave\] \*1\* \_2\_ \~3\~ \\](https://media.discordapp.net/stickers/789.png?size=256)""",
            formatStickerLink("""[wave] *1* _2_ ~3~ \""", "https://media.discordapp.net/stickers/789.png?size=160")
        )
        assertNull(formatStickerLink("lottie", "https://media.discordapp.net/stickers/789.json?size=160"))
        assertNull(formatStickerLink("missing", null))
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var themesSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            themesSwitch = board.add("localThemes", "Nitro", "Local themes", "", default = true, Applies.AFTER_RESTART)
                .also(::localThemes)
            board.add("premiumAppIcons", "Nitro", "Premium app icons", "", default = true, Applies.AFTER_RESTART)
                .also(::premiumAppIcons)
            board.add("betterStreamQuality", "Nitro", "Better stream quality", "", default = true, Applies.AFTER_RESTART)
                .also(::betterStreamQuality)
            board.add("freemoji", "Nitro", "Freemoji", "", default = true, Applies.AT_ONCE)
                .also(::freemoji)
            board.add("stickerLinks", "Nitro", "Sticker links", "", default = true, Applies.AT_ONCE)
                .also(::stickerLinks)
        }
    }
}
