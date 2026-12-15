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
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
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

    @Test
    fun `keeps Nitro client themes locally when sync across clients is enabled`() {
        val persisted = mutableMapOf<String, String>()
        LocalThemes.resetForTest()
        LocalThemes.readPersisted = persisted::get
        LocalThemes.writePersisted = { key, value ->
            if (value == null) persisted.remove(key) else persisted[key] = value
        }

        val versions = messageField(1, listOf(varintField(3, 42)))
        val baseServerProto = encodeBase64(
            protoMessage(listOf(versions, messageField(13, listOf(varintField(1, 1)))))
        )
        // Initial READY for a free user: no Nitro client theme yet.
        val ready1 = FakeDiscord.received(
            "READY",
            """{"user":{"id":"u1","perks":{"active_perks_bitmask":[0]}},"user_settings_proto":"$baseServerProto"}"""
        )
        assertNull(clientThemeOf(ready1.getString("user_settings_proto")))

        // Selecting a Light Nitro gradient sends theme=2 + client_theme_settings(preset=15).
        val gradient15 = protoMessage(listOf(messageField(2, listOf(varintField(1, 15)))))
        val patchPayload = encodeBase64(
            protoMessage(
                listOf(
                    messageField(
                        13,
                        listOf(
                            varintField(1, 2),
                            ProtoField(3, WIRE_LENGTH_DELIMITED, gradient15)
                        )
                    )
                )
            )
        )
        val forwarded = FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$patchPayload"}"""
        )
        assertTrue(forwarded.forwarded)
        val sentSettings = assertNotNull(forwarded.forwardedBody).getString("settings")
        // Outgoing PATCH keeps theme=2 but strips client_theme_settings so Discord accepts it.
        assertEquals(2L, themeOf(sentSettings))
        assertNull(clientThemeOf(sentSettings))
        assertEquals(encodeBase64(gradient15), persisted["local_theme_u1"])

        // Server answers with the stripped proto; onResponse re-injects the local Nitro theme.
        val serverLightProto = encodeBase64(
            protoMessage(listOf(versions, messageField(13, listOf(varintField(1, 2)))))
        )
        val patchResponse = FakeDiscord.response(
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$serverLightProto"}""",
            method = "PATCH",
            requestBody = """{"settings":"$patchPayload"}"""
        )
        assertContentEquals(gradient15, clientThemeOf(patchResponse.getString("settings")))
        assertEquals(2L, themeOf(patchResponse.getString("settings")))

        // Gateway USER_SETTINGS_PROTO_UPDATE (full and partial with appearance) also re-injects it.
        val fullUpdate = FakeDiscord.received(
            "USER_SETTINGS_PROTO_UPDATE",
            """{"settings":{"type":1,"proto":"$serverLightProto"},"partial":false}"""
        )
        assertContentEquals(gradient15, clientThemeOf(fullUpdate.getJSONObject("settings").getString("proto")))

        // GetUserSettingsProto also re-injects it.
        val fetched = FakeDiscord.response(
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$serverLightProto"}"""
        )
        assertContentEquals(gradient15, clientThemeOf(fetched.getString("settings")))

        // Simulated restart: memory cleared, READY arrives from Discord without client_theme_settings.
        LocalThemes.resetForTest()
        val readyAfterRestart = FakeDiscord.received(
            "READY",
            """{"user":{"id":"u1","perks":{"active_perks_bitmask":[0]}},"user_settings_proto":"$serverLightProto"}"""
        )
        assertContentEquals(gradient15, clientThemeOf(readyAfterRestart.getString("user_settings_proto")))
    }

    @Test
    fun `answers client-theme-only proto patches locally, keeps theme across unrelated edits, and clears on base theme`() {
        val persisted = mutableMapOf<String, String>()
        LocalThemes.resetForTest()
        LocalThemes.readPersisted = persisted::get
        LocalThemes.writePersisted = { key, value ->
            if (value == null) persisted.remove(key) else persisted[key] = value
        }

        val versions = messageField(1, listOf(varintField(3, 9)))
        val serverDarkProto = encodeBase64(
            protoMessage(listOf(versions, messageField(13, listOf(varintField(1, 1)))))
        )
        FakeDiscord.received(
            "READY",
            """{"user":{"id":"u2","perks":{"active_perks_bitmask":[0]}},"user_settings_proto":"$serverDarkProto"}"""
        )

        // Changing only client_theme_settings leaves nothing for Discord; answered locally with 200 OK.
        val gradient20 = protoMessage(listOf(messageField(2, listOf(varintField(1, 20)))))
        val clientThemeOnly = encodeBase64(
            protoMessage(listOf(messageField(13, listOf(ProtoField(3, WIRE_LENGTH_DELIMITED, gradient20)))))
        )
        val localResult = FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$clientThemeOnly"}"""
        )
        assertFalse(localResult.forwarded)
        val reply = assertNotNull(localResult.reply)
        assertEquals(200, reply.status)
        val replyJson = JSONObject(reply.payload.decodeToString())
        assertFalse(replyJson.getBoolean("out_of_date"))
        assertContentEquals(gradient20, clientThemeOf(replyJson.getString("settings")))
        assertEquals(1L, themeOf(replyJson.getString("settings")))

        // Toggling an unrelated AppearanceSettings field (developer_mode = field 2) keeps the saved theme,
        // and a partial USER_SETTINGS_PROTO_UPDATE carrying only developer_mode preserves appearance.theme.
        val devModePatch = encodeBase64(protoMessage(listOf(messageField(13, listOf(varintField(2, 1))))))
        val devModeResult = FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$devModePatch"}"""
        )
        assertTrue(devModeResult.forwarded)
        assertEquals(encodeBase64(gradient20), persisted["local_theme_u2"])

        val partialDevMode = FakeDiscord.received(
            "USER_SETTINGS_PROTO_UPDATE",
            """{"settings":{"type":1,"proto":"$devModePatch"},"partial":true}"""
        )
        assertContentEquals(gradient20, clientThemeOf(partialDevMode.getJSONObject("settings").getString("proto")))

        // A subsequent gradient-only PATCH answered locally must still carry theme=1 from before the partial update.
        val gradient21 = protoMessage(listOf(messageField(2, listOf(varintField(1, 21)))))
        val clientTheme21 = encodeBase64(
            protoMessage(listOf(messageField(13, listOf(ProtoField(3, WIRE_LENGTH_DELIMITED, gradient21)))))
        )
        var writes = 0
        LocalThemes.writePersisted = { key, value ->
            writes++
            if (value == null) persisted.remove(key) else persisted[key] = value
        }
        val localResult21 = FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$clientTheme21"}"""
        )
        assertFalse(localResult21.forwarded)
        val reply21 = JSONObject(assertNotNull(localResult21.reply).payload.decodeToString()).getString("settings")
        assertContentEquals(gradient21, clientThemeOf(reply21))
        assertEquals(1L, themeOf(reply21))
        assertEquals(1, writes)

        // Sending the exact same gradient again skips redundant synchronous preference commits.
        FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$clientTheme21"}"""
        )
        assertEquals(1, writes)

        // Switching back to a regular theme (empty client_theme_settings) clears the saved local theme.
        val clearPatch = encodeBase64(
            protoMessage(
                listOf(
                    messageField(
                        13,
                        listOf(
                            varintField(1, 1),
                            ProtoField(3, WIRE_LENGTH_DELIMITED, byteArrayOf())
                        )
                    )
                )
            )
        )
        val cleared = FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$clearPatch"}"""
        )
        assertTrue(cleared.forwarded)
        assertNull(persisted["local_theme_u2"])
        val afterClear = FakeDiscord.response(
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$serverDarkProto"}"""
        )
        assertNull(clientThemeOf(afterClear.getString("settings")))

        // Setting a theme again and clearing via base theme alone (without field 3) also clears it.
        FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$clientThemeOnly"}"""
        )
        assertNotNull(persisted["local_theme_u2"])
        val baseThemeOnly = encodeBase64(protoMessage(listOf(messageField(13, listOf(varintField(1, 4))))))
        FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$baseThemeOnly"}"""
        )
        assertNull(persisted["local_theme_u2"])
    }

    @Test
    fun `leaves native theme sync untouched for accounts that already have real Nitro`() {
        val persisted = mutableMapOf<String, String>()
        LocalThemes.resetForTest()
        LocalThemes.readPersisted = persisted::get
        LocalThemes.writePersisted = { key, value ->
            if (value == null) persisted.remove(key) else persisted[key] = value
        }

        val realNitroMask = 1L shl LocalNitro.CLIENT_THEMES
        val serverDarkProto = encodeBase64(protoMessage(listOf(messageField(13, listOf(varintField(1, 1))))))
        FakeDiscord.received(
            "READY",
            """{"user":{"id":"nitro","perks":{"active_perks_bitmask":[$realNitroMask]}},"user_settings_proto":"$serverDarkProto"}"""
        )

        val gradient15 = protoMessage(listOf(messageField(2, listOf(varintField(1, 15)))))
        val patchPayload = encodeBase64(
            protoMessage(listOf(messageField(13, listOf(ProtoField(3, WIRE_LENGTH_DELIMITED, gradient15)))))
        )
        val forwarded = FakeDiscord.request(
            "PATCH",
            "https://discord.com/api/v9/users/@me/settings-proto/1",
            """{"settings":"$patchPayload"}"""
        )
        assertTrue(forwarded.forwarded)
        assertContentEquals(gradient15, clientThemeOf(assertNotNull(forwarded.forwardedBody).getString("settings")))
        assertTrue(persisted.isEmpty())
    }

    @Test
    fun `round-trips base64 and protobuf messages`() {
        for (len in 0..16) {
            val bytes = ByteArray(len) { (it * 37 + 13).toByte() }
            assertContentEquals(bytes, decodeBase64(encodeBase64(bytes)))
        }
    }

    private fun varintField(number: Int, value: Long): ProtoField {
        val out = java.io.ByteArrayOutputStream()
        var rest = value
        while (rest and 0x7FL.inv() != 0L) {
            out.write(((rest and 0x7F) or 0x80).toInt())
            rest = rest ushr 7
        }
        out.write(rest.toInt())
        return ProtoField(number, WIRE_VARINT, out.toByteArray())
    }

    private fun appearanceFields(encoded: String): List<ProtoField> =
        protoFields(decodeBase64(encoded))
            .filter { it.number == 13 && it.type == WIRE_LENGTH_DELIMITED }
            .flatMap { protoFields(it.value) }

    private fun clientThemeOf(encoded: String): ByteArray? =
        appearanceFields(encoded).lastOrNull { it.number == 3 && it.type == WIRE_LENGTH_DELIMITED }?.value

    private fun themeOf(encoded: String): Long? =
        appearanceFields(encoded).lastOrNull { it.number == 1 && it.type == WIRE_VARINT }?.value
            ?.foldIndexed(0L) { i, sum, b -> sum or ((b.toLong() and 0x7F) shl (7 * i)) }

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
