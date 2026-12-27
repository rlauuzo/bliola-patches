// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.premium

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.OwnCalls
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.rest.Rest
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.json.JSONObject
import org.junit.BeforeClass

class LocalFavoritesTest {
    private var saved = emptySet<String>()

    /** The favorites of an account whose phone starts with [channels], once Discord sent that it has [discord]. */
    private fun account(channels: List<ByteArray> = emptyList(), discord: List<ByteArray>? = emptyList()): PhoneFavorites {
        saved = channels.map(::base64).toSet()
        return PhoneFavorites("1", saved) { saved = it }.also { if (discord != null) it.received(settings(discord)) }
    }

    @Test
    fun `keeps a new favorite on the phone and adds it to what Discord sends`() {
        val account = account(discord = listOf(channel(1)))
        assertEquals(settings(channel(1), SHOWN), account.sent(settings(channel(1), channel(2), SHOWN)))
        assertEquals(settings(channel(1), SHOWN, channel(2)), account.received(settings(channel(1), SHOWN)))

        val restarted = PhoneFavorites("1", saved) { }
        assertEquals(settings(channel(1), SHOWN, channel(2)), restarted.received(settings(channel(1), SHOWN)))
    }

    // The length of a message of 128 bytes or more takes two bytes.
    @Test
    fun `keeps 200 favorites on the phone`() {
        val channels = (1..200).map(::channel)
        assertEquals(settings(), account().sent(settings(channels)))
        assertEquals(settings(channels + SHOWN), PhoneFavorites("1", saved) { }.received(settings()))
    }

    @Test
    fun `sends Discord the changes to its own favorites`() {
        val account = account(listOf(channel(3)), discord = listOf(channel(1), channel(2)))
        assertEquals(settings(channel(2, place = 5)), account.sent(settings(channel(2, place = 5), channel(3))))
        // Channel 1 is gone from Discord, so it is a new favorite when it comes back.
        assertEquals(settings(channel(2)), account.sent(settings(channel(1), channel(2), channel(3))))
    }

    @Test
    fun `forgets a favorite removed on the phone, and one that Discord has too`() {
        val account = account(listOf(channel(1), channel(2), channel(3)))
        account.sent(settings(channel(2), channel(3)))
        assertEquals(setOf(base64(channel(2)), base64(channel(3))), saved)

        assertEquals(settings(channel(2), SHOWN, channel(3)), account.received(settings(channel(2), SHOWN)))
        assertEquals(setOf(base64(channel(3))), saved)
    }

    @Test
    fun `leaves changes to other settings as they are`() {
        val account = account(listOf(channel(2)), discord = listOf(channel(1)))
        assertEquals(base64(OTHERS), account.received(base64(OTHERS), partial = true))
        assertEquals(base64(OTHERS), account.sent(base64(OTHERS)))
        assertEquals(settings(channel(1)), account.sent(settings(channel(1), channel(2))), "Discord's or the phone's favorites were forgotten")
    }

    @Test
    fun `shows the list for the phone's favorites unless it was hidden`() {
        assertEquals(settings(channel(2), SHOWN), account(listOf(channel(2))).received(settings()))
        assertEquals(settings(HIDDEN, channel(2)), account(listOf(channel(2))).received(settings(HIDDEN)))
    }

    // Other devices would show an empty list.
    @Test
    fun `tells Discord that the list is shown only when it has favorites or the phone has none`() {
        assertEquals(settings(), account(listOf(channel(2))).sent(settings(channel(2), SHOWN)))
        assertEquals(settings(), account(listOf(channel(2))).sent(settings(SHOWN)))
        assertEquals(settings(HIDDEN), account(listOf(channel(2))).sent(settings(channel(2), HIDDEN)))
        assertEquals(settings(SHOWN), account().sent(settings(SHOWN)))
    }

    // A favorite the phone doesn't know may be one of Discord's, which would be lost if it were taken for a new one.
    @Test
    fun `keeps back only known favorites until Discord's are known`() {
        val account = account(listOf(channel(2)), discord = null)
        assertEquals(settings(channel(1)), account.sent(settings(channel(1), channel(2))))
        assertEquals(setOf(base64(channel(2))), saved)
    }

    @Test
    fun `edits the favorites in everything Discord and Phoenix send`() {
        stored["10"] = setOf(base64(channel(2)))
        val both = settings(channel(1), SHOWN, channel(2))
        val discord = settings(channel(1), SHOWN)

        assertEquals(both, ready("10", discord).getString("user_settings_proto"))
        assertEquals(both, settingsUpdate(type = 1, discord).getString("proto"))
        assertEquals(both, FakeDiscord.response("$SETTINGS/1", answer(discord)).getString("settings"))
        assertEquals(discord to both, save(type = 1, both, answered = discord))

        // The other types number their fields differently.
        assertEquals(discord, settingsUpdate(type = 2, discord).getString("proto"))
        assertEquals(discord, FakeDiscord.response("$SETTINGS/2", answer(discord)).getString("settings"))
        assertEquals(both to discord, save(type = 2, both, answered = discord))
    }

    @Test
    fun `keeps the favorites of each account`() {
        stored["20"] = setOf(base64(channel(2)))
        ready("20", settings())
        assertEquals(settings(channel(1)), ready("21", settings(channel(1))).getString("user_settings_proto"))
        assertEquals(settings(channel(2), SHOWN), ready("20", settings()).getString("user_settings_proto"))
    }

    @Test
    fun `asks for Discord's favorites once when Ready leaves them out`() {
        // Another test class may have sent the first request, before which Rest throws.
        Rest::class.java.getDeclaredField("api").apply { isAccessible = true }.set(Rest, null)
        ready("30", null)
        repeat(2) { FakeDiscord.request("GET", "https://discord.com/api/v9/users/@me") }
        val request = FakeDiscord.requests.single()
        assertEquals("GET" to "$SETTINGS/1", request.method to request.url)

        FakeDiscord.answer(request, answer(settings(channel(1))))
        assertEquals(settings(channel(1)), save(type = 1, settings(channel(1), channel(2)), answered = settings(channel(1))).first)
        ready("30", null)
        assertEquals(1, FakeDiscord.requests.size, "Discord's favorites are already known")
    }

    private fun ready(user: String, settings: String?) =
        FakeDiscord.received("READY", JSONObject().put("user", JSONObject().put("id", user)).putOpt("user_settings_proto", settings).toString())

    private fun settingsUpdate(type: Int, settings: String) = FakeDiscord
        .received("USER_SETTINGS_PROTO_UPDATE", """{"settings":{"type":$type,"proto":"$settings"},"partial":false}""")
        .getJSONObject("settings")

    private fun answer(settings: String) = """{"settings":"$settings"}"""

    /** What Discord gets when Phoenix saves [settings], and what Phoenix gets when Discord has [answered]. */
    private fun save(type: Int, settings: String, answered: String): Pair<String, String> {
        lateinit var reply: ByteArray
        val request = Networking.Request(7, "PATCH", "$SETTINGS/$type", emptyList(), payload = answer(settings).toByteArray())
        val sent = OwnCalls.request(assertNotNull(Host.invoke(FakeDiscord.phoenixCall(Networking.Request, request) { reply = it })))
        Host.send(Http(id = 7, status = 200, payload = answer(answered).toByteArray()))
        val received = assertNotNull(FakeDiscord.deliver(reply)).decodeToString()
        return JSONObject(sent.payload.decodeToString()).getString("settings") to
                JSONObject(received.substring(received.indexOf('{'))).getString("settings")
    }

    private fun FakeDiscord.answer(request: Networking.Request, body: String) {
        lateinit var frame: ByteArray
        phoenixCall(Networking.Request, request) { frame = it }
        Host.send(Http(id = request.id, status = 200, payload = body.toByteArray()))
        deliver(frame)
    }

    @BeforeTest
    fun turnOn() {
        stored.clear()
        FakeDiscord.requests.clear()
        board.set(gate, true)
    }

    @AfterTest
    fun turnOff() = board.set(gate, false)

    companion object {
        private const val SETTINGS = "https://discord.com/api/v9/users/@me/settings-proto"

        // A varint of two bytes, 4 fixed bytes and a message, which the feature has to pass over.
        private val OTHERS = byteArrayOf(8, 0x96.toByte(), 1, 0x25, 1, 2, 3, 4) + field(6, byteArrayOf(8, 1))
        private val SHOWN = field(3, byteArrayOf(8, 1))
        private val HIDDEN = field(3, byteArrayOf())

        private fun base64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

        private fun field(number: Int, value: ByteArray): ByteArray {
            val length = if (value.size < 128) byteArrayOf(value.size.toByte()) else byteArrayOf((value.size % 128 + 128).toByte(), (value.size / 128).toByte())
            return byteArrayOf((number * 8 + 2).toByte()) + length + value
        }

        /** The entry of channel [id], whose id is 8 fixed bytes, at [place] in the list. */
        private fun channel(id: Int, place: Int = 1) = field(1, byteArrayOf(9, id.toByte(), 0, 0, 0, 0, 0, 0, 0) + field(2, byteArrayOf(16, place.toByte())))

        private fun settings(favorites: List<ByteArray>) = base64(OTHERS + field(15, favorites.fold(byteArrayOf()) { all, field -> all + field }))

        private fun settings(vararg favorites: ByteArray) = settings(favorites.toList())

        // The feature keeps the account of the last Ready, so each test has accounts of its own.
        private val stored = HashMap<String, Set<String>>()
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var gate: Switch

        @JvmStatic
        @BeforeClass
        fun install() {
            FakeDiscord.install()
            // The feature has no switch. This one keeps it from the other test classes, which share this Phoenix.
            gate = board.add("localFavorites", "", "", "", default = false, Applies.AT_ONCE)
            gate.gated { localFavorites { user -> PhoneFavorites(user, stored[user].orEmpty()) { stored[user] = it } } }
        }
    }
}
