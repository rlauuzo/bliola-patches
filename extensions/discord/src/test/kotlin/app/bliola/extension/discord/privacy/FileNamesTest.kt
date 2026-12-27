// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.privacy

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.OwnCalls
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.junit.BeforeClass

class FileNamesTest {
    @BeforeTest
    fun turnOn() = board.set(switch, true)

    @AfterTest
    fun turnOff() = board.set(switch, false)

    /** The body the server at [url] gets when Phoenix sends [body]. */
    private fun sent(body: String, url: String, method: String = "POST"): JSONObject {
        val send = Networking.Request(7, method, url, emptyList(), payload = body.toByteArray())
        val forwarded = assertNotNull(Host.invoke(FakeDiscord.phoenixCall(Networking.Request, send)))
        return JSONObject(OwnCalls.request(forwarded).payload.decodeToString())
    }

    private fun api(path: String) = "https://discord.com/api/v9/$path"

    private fun assertRandom(extension: String, name: String) =
        assertTrue(Regex("[a-z0-9]{8}" + Regex.escape(extension)).matches(name), "$name is not a random name ending in $extension")

    @Test
    fun `gives an upload a random name and keeps the rest of it`() {
        val file = sent("""{"files":[{"id":"0","filename":"Holiday 2026.JPG","file_size":5}]}""", api("channels/1/attachments"))
            .getJSONArray("files").getJSONObject(0)
        assertRandom(".JPG", file.getString("filename"))
        assertEquals("0", file.getString("id"))
        assertEquals(5, file.getInt("file_size"))
    }

    @Test
    fun `gives the file a random name in everything that sends it`() {
        val message = """{"content":"hi","attachments":[$UPLOADED]}"""
        val bodies = listOf(
            sent(message, api("channels/1/messages")),
            sent(message, api("channels/1/messages/2"), "PATCH"),
            sent(message, api("users/@me/scheduled-messages")),
            sent("""{"name":"post","message":$message}""", api("channels/1/threads")).getJSONObject("message"),
            sent("""{"type":2,"data":$message}""", api("interactions")).getJSONObject("data")
        )
        for (body in bodies) {
            val file = body.getJSONArray("attachments").getJSONObject(0)
            assertRandom(".pdf", file.getString("filename"))
            assertEquals("up/cv.pdf", file.getString("uploaded_filename"))
            assertEquals("hi", body.getString("content"))
        }
    }

    // Discord takes a name for a kept file as a rename, and a waveform marks a voice message.
    @Test
    fun `leaves files already on a message and voice messages alone`() {
        for (file in listOf("""{"id":"81","filename":"old.jpg"}""", """{"id":"0","filename":"voice-message.ogg","uploaded_filename":"up/v.ogg","waveform":"AA=="}""")) {
            val attachments = sent("""{"attachments":[$UPLOADED,$file]}""", api("channels/1/messages/2"), "PATCH").getJSONArray("attachments")
            assertEquals(JSONObject(file).toString(), attachments.getJSONObject(1).toString())
        }
    }

    @Test
    fun `leaves the contents of an uploaded JSON file alone`() {
        val file = """{"attachments":[$UPLOADED]}"""
        assertEquals(JSONObject(file).toString(), sent(file, "https://uploads.example.com/up/export.json", "PUT").toString())
    }

    @Test
    fun `keeps a common file type and the spoiler mark, and nothing else of the name`() {
        assertRandom(".tar.gz", randomName("backup.tar.gz"))
        assertRandom(".mp4", randomName("a.b.mp4"))
        for (name in listOf("notes", "v2. Final copy", "Contract John.Smith", "scan 2026.12.27", "John.tar.Smith")) assertRandom("", randomName(name))
        val spoiler = randomName("SPOILER_ending.png")
        assertTrue(spoiler.startsWith("SPOILER_"))
        assertRandom(".png", spoiler.removePrefix("SPOILER_"))
        assertNotEquals(randomName("a.png"), randomName("a.png"))
    }

    @Test
    fun `leaves names alone while the switch is off`() {
        board.set(switch, false)
        val message = """{"attachments":[$UPLOADED]}"""
        assertEquals(JSONObject(message).toString(), sent(message, api("channels/1/messages")).toString())
        val upload = """{"files":[{"id":"0","filename":"cv.pdf"}]}"""
        assertEquals(JSONObject(upload).toString(), sent(upload, api("channels/1/attachments")).toString())
    }

    companion object {
        private const val UPLOADED = """{"id":"0","filename":"cv.pdf","uploaded_filename":"up/cv.pdf"}"""
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var switch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            switch = board.add("anonymousFileNames", "Privacy", "Anonymous file names", "", default = false, Applies.AT_ONCE)
                .also(::anonymousFileNames)
        }
    }
}
