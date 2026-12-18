// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.Node
import app.bliola.extension.discord.phoenix.OwnCalls
import app.bliola.extension.discord.phoenix.node
import app.bliola.extension.discord.phoenix.render
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.ui.Views
import app.reseam.discord.phoenix.ui.accessibilityLabel
import app.reseam.discord.phoenix.ui.record
import app.reseam.discord.phoenix.ui.uri
import app.reseam.discord.phoenix.ui.view
import app.reseam.discord.phoenix.wire
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.json.JSONObject
import org.junit.BeforeClass

private const val SETTINGS_URL = "https://discord.com/api/v9/users/@me/settings-proto/2"
private const val PHOTO = "https://cdn.discordapp.com/attachments/1/2/photo.png"
private const val SHOWN_PHOTO = "https://media.discordapp.net/attachments/1/2/photo.png?ex=aa&is=bb&hm=cc&=&format=webp&width=400"
private const val CLIP = "https://cdn.discordapp.com/attachments/1/3/clip.mp4"
private const val ADD = "Add to Favorites"
private const val REMOVE = "Remove from Favorites"

class FavoriteMediaTest {
    private val requests = ArrayDeque<Networking.Request>()
    private val queued = ArrayDeque<ByteArray>()

    @BeforeTest
    fun start() {
        board.set(switch, true)
        // Rest sends nothing before Discord's own first request.
        FakeDiscord.request("GET", "https://discord.com/api/v9/users/@me")
        newSession()
    }

    @AfterTest
    fun stop() = board.set(switch, false)

    private fun newSession() {
        received("READY", "{}")
    }

    /** Sends a gateway event, and then takes back the connection that FakeDiscord replaces to send it. */
    private fun received(type: String, data: String) {
        FakeDiscord.received(type, data)
        Phoenix.connect(enqueue = { queued += it }, call = { requests += OwnCalls.request(it) })
    }

    // Discord's favorites, with a field this code doesn't know at each level and an order past 32 bits.
    private val category = payloadField(3, payloadField(2, "cats".encodeToByteArray()))
    private val tenorValue = varintField(1, 2) + payloadField(2, "https://media.tenor.com/a.mp4".encodeToByteArray()) +
        varintField(5, 5_000_000_000) + payloadField(6, "cats".encodeToByteArray())
    private val tenor = payloadField(1, payloadField(1, "https://tenor.com/view/a".encodeToByteArray()) + payloadField(2, tenorValue))

    private fun photo(key: String = PHOTO, order: Long = 1) =
        payloadField(1, payloadField(1, key.encodeToByteArray()) + payloadField(2, varintField(5, order)))

    /** The frecency settings as the server sends them, with emoji frecency after the favorites. */
    private fun settings(favorites: ByteArray?, version: Long = 7): String =
        Base64.encode(payloadField(1, varintField(3, version)) + (favorites?.let { payloadField(2, it) } ?: byteArrayOf()) + payloadField(4, byteArrayOf()))

    /** Answers the next request, which must be a [method], and returns its body. */
    private fun answer(method: String, body: String, status: Int = 200): JSONObject? {
        val request = requests.removeFirst()
        assertEquals(method to SETTINGS_URL, request.method to request.url)
        Host.send(Http(id = request.id, status = status, payload = body.toByteArray()))
        while (queued.isNotEmpty()) FakeDiscord.deliver(queued.removeFirst())
        return request.payload.decodeToString().takeIf { it.isNotEmpty() }?.let(::JSONObject)
    }

    private fun load(settings: String) = answer("GET", """{"settings":"$settings"}""")

    /** The favorites a save sends, as the bytes of their field, which must be the only one. */
    private fun JSONObject.favorites(): ByteArray = protoFields(Base64.decode(getString("settings"))).single().also { assertEquals(2, it.number) }.payload

    private fun image(url: String = SHOWN_PHOTO) = node("image", "uri" to wire(url))

    private fun page(media: Node) = node("view", "width" to wire(300.0), "height" to wire(200.0), children = listOf(media))

    private fun viewer(vararg pages: Node, index: Int = 0, discordStar: Boolean = false) = node(
        "modal",
        children = listOf(
            node("hscroll", "page" to record("index" to wire(index)), children = pages.toList()),
            node("view", "accessibilityId" to wire("viewer-header"), children = listOf(
                node("view", children = listOfNotNull(
                    node("view", "accessibilityId" to wire("viewer-more"), children = listOf(node("image", "uri" to wire("res://ic_mana_more_vertical")))),
                    node("view", "accessibilityId" to wire("viewer-favorite")).takeIf { discordStar }
                ))
            ))
        )
    )

    /** Renders [viewer] and returns the label of the star in it, or null without one. */
    private fun star(viewer: Node = viewer(page(image()))): String? {
        render(viewer)
        val star = Views.all(STAR).singleOrNull() ?: return null
        val icon = if (star.accessibilityLabel == REMOVE) "res://ic_mana_star" else "res://ic_mana_star_outline"
        assertEquals(icon, star.children.single().uri)
        return star.accessibilityLabel
    }

    private fun tapStar() {
        lateinit var frame: ByteArray
        Views.connect { frame = it }
        Views.send(Views.all(STAR).single(), "press", WireValue.Record())
        assertNull(Views.dispatch(frame), "Discord must not get the press of a button it did not draw")
    }

    @Test
    fun `adds the media after the other favorites, which keep every byte`() {
        assertNull(star())
        load(settings(category + tenor))
        assertEquals(ADD, star())
        tapStar()
        load(settings(category + tenor))

        val body = answer("PATCH", """{"settings":"${settings(category + tenor + photo())}"}""")!!
        assertEquals(7, body.getLong("required_data_version"))
        val value = varintField(1, 1) + payloadField(2, SHOWN_PHOTO.encodeToByteArray()) + varintField(3, 300) + varintField(4, 200) +
            varintField(5, 5_000_000_001)
        val added = payloadField(1, payloadField(1, PHOTO.encodeToByteArray()) + payloadField(2, value))
        assertContentEquals(category + tenor + added, body.favorites())
        assertEquals(REMOVE, star())
    }

    @Test
    fun `removes the media, also one kept under a signed link, and nothing else`() {
        star()
        val favorites = tenor + photo("$PHOTO?ex=11&is=22&hm=33&") + category
        load(settings(favorites))
        assertEquals(REMOVE, star())
        tapStar()
        load(settings(favorites))
        assertContentEquals(tenor + category, answer("PATCH", """{"settings":""}""")!!.favorites())
        assertEquals(ADD, star())
    }

    @Test
    fun `shows no star beside Discord's own`() {
        assertNull(star(viewer(page(image()), discordStar = true)))
        assertEquals(0, requests.size)
        star()
        load(settings(tenor))
        assertNull(star(viewer(page(image()), discordStar = true)))
    }

    @Test
    fun `stars the media of the page shown, and a video only by its own file`() {
        star()
        load(settings(payloadField(1, payloadField(1, CLIP.encodeToByteArray()))))
        val video = page(node("view", children = listOf(image("$CLIP?format=webp"), node("video", "src" to wire("$CLIP?ex=1")))))
        assertEquals(ADD, star(viewer(page(image()), video, index = 0)))
        assertEquals(REMOVE, star(viewer(page(image()), video, index = 1)))
        assertNull(star(viewer(page(image("$CLIP?format=webp")))))
        assertNull(star(viewer(page(image("https://example.com/clip.mp4?token=1")))))
        assertNull(star(viewer(page(image("file:///data/picked.png")))))
    }

    @Test
    fun `neither shows a star nor saves when the settings cannot be read`() {
        star()
        val whole = Base64.decode(settings(tenor))
        load(Base64.encode(whole.copyOf(whole.size - 3)))
        assertNull(star())

        newSession()
        star()
        load(settings(tenor))
        star()
        tapStar()
        load(Base64.encode(whole.copyOf(whole.size - 3)))
        assertEquals(0, requests.size)
        assertNull(star())
    }

    @Test
    fun `does not save over settings that carry no version`() {
        star()
        load(settings(tenor))
        star()
        tapStar()
        load("")
        assertEquals(0, requests.size)
    }

    @Test
    fun `starts over from the current settings when they changed meanwhile`() {
        star()
        load(settings(tenor))
        star()
        tapStar()
        load(settings(tenor))
        answer("PATCH", """{"settings":"","out_of_date":true}""")
        load(settings(tenor + category, version = 8))
        val body = answer("PATCH", """{"settings":""}""")!!
        assertEquals(8, body.getLong("required_data_version"))
        assertContentEquals(tenor + category, body.favorites().copyOf((tenor + category).size))
        assertEquals(REMOVE, star())
    }

    @Test
    fun `keeps the star as it was when Discord refuses the change`() {
        star()
        load(settings(tenor))
        star()
        tapStar()
        load(settings(tenor))
        answer("PATCH", """{"code":50035}""", status = 400)
        assertEquals(ADD, star())
        // A refused change holds up no later one.
        tapStar()
        load(settings(tenor))
        answer("PATCH", """{"settings":""}""")
        assertEquals(REMOVE, star())
    }

    @Test
    fun `saves once for two quick taps`() {
        star()
        load(settings(tenor))
        star()
        tapStar()
        tapStar()
        load(settings(tenor))
        answer("PATCH", """{"settings":""}""")
        load(settings(tenor + photo()))
        assertEquals(0, requests.size)
        assertEquals(REMOVE, star())
    }

    @Test
    fun `follows changes made elsewhere, and ignores other settings and updates that leave the favorites out`() {
        star()
        load(settings(tenor))
        update(settings(photo()), type = 1)
        update(settings(favorites = null), partial = true)
        assertEquals(ADD, star())
        update(settings(photo()), partial = true)
        assertEquals(REMOVE, star())
        update(settings(favorites = null), partial = false)
        assertEquals(ADD, star())
        update("not base64!", partial = true)
        assertNull(star())
        // The load just before must not hold up the one that brings the star back.
        load(settings(photo()))
        assertEquals(REMOVE, star())
    }

    private fun update(settings: String, partial: Boolean = true, type: Int = 2) {
        received("USER_SETTINGS_PROTO_UPDATE", """{"settings":{"type":$type,"proto":"$settings"},"partial":$partial}""")
    }

    @Test
    fun `keeps one account's favorites from the next one`() {
        star()
        load(settings(photo()))
        assertEquals(REMOVE, star())
        tapStar()
        newSession()
        // The answer for the last account comes in after the switch.
        load(settings(photo()))
        assertEquals(0, requests.size)
        assertNull(star())
        load(settings(tenor))
        assertEquals(ADD, star())
    }

    @Test
    fun `draws the star again when a swipe brings other media`() {
        var refreshes = 0
        Views.connectRenderer { refreshes++ }
        try {
            render(viewer(page(image()), page(image(CLIP.replace("mp4", "png"))), index = 0))
            refreshes = 0
            render(viewer(page(image()), page(image(CLIP.replace("mp4", "png"))), index = 1))
            assertEquals(1, refreshes)
            render(viewer(page(image()), page(image(CLIP.replace("mp4", "png"))), index = 1))
            assertEquals(1, refreshes)
        } finally {
            Views.connectRenderer { }
        }
    }

    @Test
    fun `names media by a link that stays the same`() {
        assertEquals(PHOTO, favoriteKey(SHOWN_PHOTO))
        assertEquals(PHOTO, favoriteKey("$PHOTO?ex=1&is=2&hm=3&"))
        assertEquals(
            "https://images-ext-1.discordapp.net/external/hash/https/example.com/a.png",
            favoriteKey("https://images-ext-1.discordapp.net/external/hash/https/example.com/a.png?format=webp&width=400")
        )
        assertEquals("https://example.com/a.png?id=1", favoriteKey("https://example.com/a.png?id=1"))
    }

    companion object {
        private val STAR = view { accessibilityId("bliola.favorite-media") }
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var switch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            switch = board.add("favoriteAnyMedia", "Media", "Favorite any media", "", default = false, Applies.AT_ONCE)
                .also(::favoriteAnyMedia)
        }
    }
}
