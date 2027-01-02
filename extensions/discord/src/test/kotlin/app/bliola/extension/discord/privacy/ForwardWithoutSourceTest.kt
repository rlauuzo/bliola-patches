// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.privacy

import android.util.Log
import app.bliola.extension.discord.chat.objects
import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.OwnCalls
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.BeforeClass

private const val SEND_ID = 7
private const val API = "https://discord.com/api/v9/channels"
private const val SOURCE_GUILD = "110000000000000400"
private const val SOURCE_CHANNEL = "110000000000000500"
private const val SOURCE_MESSAGE = "110000000000002001"
private const val DESTINATION = "990000000000000900"
private const val NONCE = "1600000000000000005"

class ForwardWithoutSourceTest {
    private class FileRequest(exchange: HttpExchange) {
        val path: String = exchange.requestURI.toString()
        val headers = exchange.requestHeaders.toMap()
        val body: ByteArray = exchange.requestBody.readBytes()
    }

    private val files = ConcurrentHashMap<String, ByteArray>()
    private val downloads = CopyOnWriteArrayList<FileRequest>()
    private val uploads = CopyOnWriteArrayList<FileRequest>()
    private var uploadStatus = 200

    private val requests = mutableListOf<Networking.Request>()
    private val answers = mutableListOf<Http>()
    private var messageOnServer = JSONObject()
    private var sendStatus = 200
    private var sendAnswer = """{"id":"3001","channel_id":"$DESTINATION"}"""
    private var cancelDuringCopy = false

    /** Runs on the patch's own thread before its call that sends the copy returns. */
    private var onSend = { }

    /** Runs before the server answers with the source message. */
    private var onRead = { }

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/attachments") { exchange ->
            downloads += FileRequest(exchange)
            val file = files[exchange.requestURI.path]
            exchange.sendResponseHeaders(if (file == null) 404 else 200, file?.size?.toLong() ?: -1)
            file?.let(exchange.responseBody::write)
            exchange.close()
        }
        createContext("/upload") { exchange ->
            uploads += FileRequest(exchange)
            exchange.sendResponseHeaders(uploadStatus, -1)
            exchange.close()
        }
    }
    private val fileHost = "http://${server.address.hostString}:${server.address.port}"

    @BeforeTest
    fun setUp() {
        current = this
        server.start()
        Log.warnings.clear()
        board.set(forwardSwitch, true)
    }

    @AfterTest
    fun tearDown() {
        listOf(forwardSwitch, namesSwitch, linksSwitch).forEach { board.set(it, false) }
        server.stop(0)
        current = null
    }

    @Test
    fun `sends a copy of the text and files that names nothing of its source`() {
        val video = Random(1).nextBytes(300_000)
        val note = Random(2).nextBytes(10)
        messageOnServer = message("look", file("81", "clip.mp4", video, "description" to "a cat"), file("82", "note.txt", note))
        val (forwarded, reply) = forward()
        assertFalse(forwarded, "Discord must not get the forward itself")

        val (read, _, _) = requests
        assertEquals("GET", read.method)
        assertTrue(read.url.startsWith("$API/$SOURCE_CHANNEL/messages?"), read.url)
        assertTrue("around=$SOURCE_MESSAGE" in read.url && "limit=1" in read.url, read.url)

        val copy = sentCopy()
        assertEquals("look", copy.getString("content"))
        assertEquals(NONCE, copy.getString("nonce"))
        assertEquals(4096, copy.getInt("flags"))
        // Discord's server then makes one message of a send and its retry.
        assertTrue(copy.getBoolean("enforce_nonce"))
        val (sentVideo, sentNote) = copy.getJSONArray("attachments").objects()
        assertEquals("clip.mp4" to "a cat", sentVideo.getString("filename") to sentVideo.getString("description"))
        assertEquals("note.txt", sentNote.getString("filename"))
        assertFalse(sentNote.has("description"))
        assertContentEquals(video, uploaded(sentVideo))
        assertContentEquals(note, uploaded(sentNote))

        val toDestination = requests.drop(1).map { "${it.url} ${it.headers} ${it.payload.decodeToString()}" } +
                uploads.map { "${it.path} ${it.headers}" }
        assertEquals(4, toDestination.size)
        for (trace in listOf(SOURCE_GUILD, SOURCE_CHANNEL, SOURCE_MESSAGE, fileHost + "/attachments")) {
            assertTrue(toDestination.none { trace in it }, "$trace is in $toDestination")
        }

        assertEquals(200, assertNotNull(reply).status)
        val answered = JSONObject(reply.payload.decodeToString())
        assertEquals("3001", answered.getString("id"))
    }

    // Java names itself or the phone as the User-Agent, and sends a form's Content-Type, which Google's storage refuses.
    @Test
    fun `gives the file hosts neither the login nor the phone's name`() {
        messageOnServer = message("", file("81", "a.png"))
        forward()
        for (request in listOf(downloads.single(), uploads.single())) {
            assertFalse("Authorization" in request.headers)
            assertEquals(listOf("Mozilla/5.0"), request.headers["User-agent"])
        }
        assertEquals(listOf(""), uploads.single().headers["Content-type"])
    }

    @Test
    fun `copies what a forwarded forward shows`() {
        val picture = Random(3).nextBytes(50)
        val shown = message("original", file("71", "first.png", picture))
        messageOnServer = message("").put("message_snapshots", JSONArray().put(JSONObject().put("message", shown)))
        forward()
        val copy = sentCopy()
        assertEquals("original", copy.getString("content"))
        assertContentEquals(picture, uploaded(copy.getJSONArray("attachments").getJSONObject(0)))
    }

    @Test
    fun `copies only the files a forward names`() {
        messageOnServer = message("text", file("81", "a.png"), file("82", "b.png"))
        forward(only = """{"attachment_ids":["82"]}""")
        assertEquals("", sentCopy().getString("content"))
        assertEquals(listOf("b.png"), sentNames())
        assertEquals(1, downloads.size)
    }

    @Test
    fun `keeps a file behind its spoiler however Discord marks it`() {
        messageOnServer = message(
            "",
            file("81", "SPOILER_a.png"),
            file("82", "b.png", fields = arrayOf("is_spoiler" to true)),
            file("83", "c.png", fields = arrayOf("flags" to 8)),
            file("84", "SPOILER_d.png", fields = arrayOf("flags" to 8)),
            file("85", "e.png", fields = arrayOf("flags" to 4))
        )
        forward()
        val names = listOf("SPOILER_a.png", "SPOILER_b.png", "SPOILER_c.png", "SPOILER_d.png", "e.png")
        assertEquals(names, sentNames())
        assertEquals(names, announcedNames())
    }

    // A waveform belongs to a message flagged as a voice message, which the copy is not.
    @Test
    fun `sends a voice message as a plain audio file`() {
        messageOnServer = message("", file("81", "voice-message.ogg", fields = arrayOf("waveform" to "AA==", "duration_secs" to 1.5))).put("flags", 8192)
        forward()
        val copy = sentCopy()
        assertEquals(4096, copy.getInt("flags"))
        assertEquals(setOf("id", "filename", "uploaded_filename"), copy.getJSONArray("attachments").getJSONObject(0).keys().asSequence().toSet())
    }

    @Test
    fun `notifies nobody the copied text mentions`() {
        messageOnServer = message("@everyone <@5>")
        forward()
        assertEquals("@everyone <@5>", sentCopy().getString("content"))
        assertEquals("""{"parse":[]}""", sentCopy().getJSONObject("allowed_mentions").toString())
        assertTrue(requests.none { it.url.endsWith("/attachments") }, "Discord refuses an upload of no files")
    }

    @Test
    fun `puts the text sent along with a forward first`() {
        messageOnServer = message("copied")
        forward(content = "mine")
        assertEquals("mine\ncopied", sentCopy().getString("content"))
    }

    @Test
    fun `answers an error and sends nothing when the message cannot be copied`() {
        val failures = mapOf(
            "only an embed" to { messageOnServer = message("").put("embeds", JSONArray().put(JSONObject().put("title", "news"))) },
            "a deleted message" to { messageOnServer = message("the next one").put("id", "2002") },
            "a file that is gone" to {
                messageOnServer = message("text", file("81", "a.png"))
                files.clear()
            },
            "a file that ends early" to {
                messageOnServer = message("text", file("81", "a.png"))
                files.replaceAll { _, bytes -> bytes.copyOf(3) }
            },
            "a refused upload" to {
                messageOnServer = message("text", file("81", "a.png"))
                uploadStatus = 403
            }
        )
        for ((name, prepare) in failures) {
            prepare()
            assertFails(name, forward())
            assertTrue(requests.none { it.url.endsWith("/messages") }, "$name sent a message")
        }
    }

    // Phoenix passes a request on when a hook throws.
    @Test
    fun `holds back a forward that does not name its source`() {
        val forward = JSONObject("""{"content":"","message_reference":{"type":1,"message_id":"$SOURCE_MESSAGE"}}""")
        assertFails("no channel", send(forward))
        assertEquals(0, requests.size)
    }

    // phoenix-runtime's Rest sends a request again after a 429, which in a channel with slowmode can be hours later.
    @Test
    fun `gives Discord the server's own answer when it refuses the copy`() {
        messageOnServer = message("text")
        for ((status, refusal) in listOf(403 to """{"message":"Missing Permissions","code":50013}""", 429 to """{"message":"Slowmode","retry_after":0.1,"code":20016}""")) {
            sendStatus = status
            sendAnswer = refusal
            val (forwarded, reply) = forward()
            assertFalse(forwarded)
            assertEquals(status to refusal, assertNotNull(reply).let { it.status to it.payload.decodeToString() })
            assertEquals(1, requests.count { it.method == "POST" }, "a second message was sent")
        }
    }

    // The answer can come before the call that sends the copy returns, and Phoenix may then use its id again.
    @Test
    fun `answers a forward with the id of the one before`() {
        messageOnServer = message("text")
        val returned = CountDownLatch(1)
        onSend = { returned.await(10, TimeUnit.SECONDS) }
        assertEquals(200, forward().second?.status)
        onSend = { }
        onRead = {
            returned.countDown()
            // Time for the first forward to finish while the second is being copied.
            Thread.sleep(100)
        }
        assertEquals(200, forward().second?.status)
    }

    @Test
    fun `sends nothing once Discord cancels the forward`() {
        messageOnServer = message("text", file("81", "a.png"))
        cancelDuringCopy = true
        assertEquals(false to null, forward())
        assertEquals(1, uploads.size, "the copy never got as far as its send")
        assertTrue(requests.none { it.url.endsWith("/messages") }, "the cancelled forward was sent")
    }

    @Test
    fun `leaves replies and ordinary messages alone`() {
        val reply = """{"message_id":"$SOURCE_MESSAGE","channel_id":"$SOURCE_CHANNEL"}"""
        for (body in listOf("""{"content":"hi"}""", """{"content":"hi","message_reference":$reply}""", """{"content":"hi","message_reference":{"type":0,${reply.drop(1)}}""")) {
            assertPasses(JSONObject(body))
        }
    }

    @Test
    fun `leaves a forward alone while the switch is off`() {
        board.set(forwardSwitch, false)
        assertPasses(forwardBody())
    }

    @Test
    fun `gives a copied file one random name while Anonymous file names is on`() {
        board.set(namesSwitch, true)
        messageOnServer = message("", file("81", "Holiday.png", fields = arrayOf("is_spoiler" to true)))
        forward()
        assertTrue(Regex("SPOILER_[a-z0-9]{8}\\.png").matches(sentNames().single()), sentNames().single())
        assertEquals(sentNames(), announcedNames())
    }

    @Test
    fun `cleans the links in copied text only while Clean sent links is on`() {
        messageOnServer = message("see https://youtu.be/a?si=1")
        forward()
        assertEquals("see https://youtu.be/a?si=1", sentCopy().getString("content"))
        board.set(linksSwitch, true)
        forward()
        assertEquals("see https://youtu.be/a", sentCopy().getString("content"))
    }

    private fun message(content: String, vararg files: JSONObject) = JSONObject()
        .put("id", SOURCE_MESSAGE)
        .put("channel_id", SOURCE_CHANNEL)
        .put("content", content)
        .put("attachments", JSONArray(files))

    private fun file(id: String, name: String, bytes: ByteArray = ByteArray(5), vararg fields: Pair<String, Any>): JSONObject {
        val path = "/attachments/$SOURCE_CHANNEL/$id/$name"
        files[path] = bytes
        val link = "$fileHost$path?ex=1&hm=2"
        return JSONObject(fields.toMap()).put("id", id).put("filename", name).put("size", bytes.size).put("url", link).put("proxy_url", link)
    }

    private fun forwardBody(content: String = "", only: String? = null): JSONObject {
        val reference = JSONObject().put("type", 1).put("message_id", SOURCE_MESSAGE).put("channel_id", SOURCE_CHANNEL).put("guild_id", SOURCE_GUILD)
        if (only != null) reference.put("forward_only", JSONObject(only))
        return JSONObject().put("content", content).put("nonce", NONCE).put("enforce_nonce", true).put("flags", 4096).put("message_reference", reference)
    }

    private fun forward(content: String = "", only: String? = null) = send(forwardBody(content, only))

    /**
     * Discord's send of [body], with the servers answering each request the patch makes. Returns whether the send
     * went on to Discord's server, and the answer Discord got back, which is null for one it cancelled.
     */
    private fun send(body: JSONObject): Pair<Boolean, Http?> {
        requests.clear()
        answers.clear()
        // The patch works on a thread of its own, so what it does arrives here to be handled in order.
        val events = LinkedBlockingQueue<() -> Unit>()
        val send = Networking.Request(SEND_ID, "POST", "$API/$DESTINATION/messages", listOf("Authorization" to "token"), payload = body.toString().toByteArray())
        val call = FakeDiscord.phoenixCall(Networking.Request, send)
        val cancel = FakeDiscord.phoenixCall(Networking.Cancel, Networking.Cancel(SEND_ID))
        Phoenix.connect(
            enqueue = { frame -> events += { FakeDiscord.deliver(frame) } },
            call = { frame ->
                val request = OwnCalls.request(frame)
                events += {
                    if (request.method == "GET") onRead()
                    if (cancelDuringCopy && request.url.endsWith("/attachments")) Host.invoke(cancel)
                    answer(request)
                }
                if (request.url.endsWith("/messages")) onSend()
            }
        )
        val passed = Host.invoke(call)
        if (passed != null) {
            assertEquals(body.toString(), JSONObject(OwnCalls.request(passed).payload.decodeToString()).toString())
            return true to null
        }
        while (answers.none { it.id == SEND_ID }) {
            val event = events.poll(if (cancelDuringCopy) 3 else 10, TimeUnit.SECONDS)
            if (event == null && cancelDuringCopy) return false to null
            assertNotNull(event, "Discord got no answer")()
        }
        return false to answers.single { it.id == SEND_ID }
    }

    private fun answer(request: Networking.Request) {
        requests += request
        val body: Any = when {
            request.method == "GET" -> JSONArray().put(messageOnServer)
            request.url.endsWith("/attachments") -> {
                val files = JSONObject(request.payload.decodeToString()).getJSONArray("files").objects()
                // Discord names the place of each file after it and tells them apart by id, here in another order.
                JSONObject().put("attachments", JSONArray(files.reversed().map { file ->
                    val name = file.getString("filename")
                    JSONObject().put("id", file.getString("id")).put("upload_url", "$fileHost/upload/$name?upload_id=x").put("upload_filename", "up/$name")
                }))
            }
            else -> sendAnswer
        }
        val status = if (request.url.endsWith("/messages")) sendStatus else 200
        Host.send(Http(id = request.id, status = status, payload = body.toString().toByteArray()))
    }

    private fun sentCopy(): JSONObject {
        val send = requests.last()
        assertEquals("POST" to "$API/$DESTINATION/messages", send.method to send.url)
        val body = JSONObject(send.payload.decodeToString())
        assertFalse(body.has("message_reference"))
        return body
    }

    private fun sentNames() = sentCopy().getJSONArray("attachments").objects().map { it.getString("filename") }

    private fun announcedNames(): List<String> {
        val request = requests.single { it.url == "$API/$DESTINATION/attachments" }
        return JSONObject(request.payload.decodeToString()).getJSONArray("files").objects().map { it.getString("filename") }
    }

    private fun uploaded(attachment: JSONObject): ByteArray {
        val name = attachment.getString("filename")
        assertEquals("up/$name", attachment.getString("uploaded_filename"))
        return uploads.single { it.path.startsWith("/upload/$name?") }.body
    }

    private fun assertFails(name: String, result: Pair<Boolean, Http?>) {
        val (forwarded, reply) = result
        assertFalse(forwarded, "$name passed the forward on")
        assertEquals(400, assertNotNull(reply).status, name)
        val error = JSONObject(reply.payload.decodeToString())
        assertTrue(error.getString("message").isNotEmpty() && error.has("code"), "$error")
        assertEquals(1, Log.warnings.size, name)
        Log.warnings.clear()
    }

    private fun assertPasses(body: JSONObject) {
        assertTrue(send(body).first, "$body was held back")
        assertEquals(0, requests.size)
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private var current: ForwardWithoutSourceTest? = null
        private lateinit var forwardSwitch: Switch
        private lateinit var namesSwitch: Switch
        private lateinit var linksSwitch: Switch

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            forwardSwitch = board.add("forwardWithoutSource", "Privacy", "Forward without source", "", default = false, Applies.AT_ONCE)
                .also(::forwardWithoutSource)
            namesSwitch = board.add("anonymousFileNames", "Privacy", "Anonymous file names", "", default = false, Applies.AT_ONCE)
                .also(::anonymousFileNames)
            linksSwitch = board.add("cleanOutgoingLinks", "Privacy", "Clean sent links", "", default = false, Applies.AT_ONCE)
                .also(::cleanOutgoingLinks)
            Phoenix.ungated { Host.onEvent(Http) { http -> current?.answers?.add(http) } }
        }
    }
}
