// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.phoenix.GuestRuntime
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.WireValue
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.MediaPicker
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.host.event.Picked
import app.reseam.discord.phoenix.host.event.Upload
import app.reseam.discord.phoenix.wire
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.BeforeClass

class PhoenixAttachmentBackendTest {
    private val outgoingCalls = CopyOnWriteArrayList<ByteArray>()
    private val outgoingRequests = CopyOnWriteArrayList<Networking.Request>()
    private val outgoingUploads = CopyOnWriteArrayList<Networking.Upload>()
    private val outgoingCancels = CopyOnWriteArrayList<Networking.Cancel>()
    private val outgoingPicks = CopyOnWriteArrayList<MediaPicker.Pick>()
    private val outgoingReleases = CopyOnWriteArrayList<MediaPicker.Release>()
    private val callOrder = CopyOnWriteArrayList<String>()

    @BeforeTest
    fun setUp() {
        PhoenixAttachmentBackend.resetForTest()
        AttachmentTracker.resetForTest()
        outgoingCalls.clear()
        outgoingRequests.clear()
        outgoingUploads.clear()
        outgoingCancels.clear()
        outgoingPicks.clear()
        outgoingReleases.clear()
        callOrder.clear()
        Phoenix.connect(enqueue = { }, call = { frame ->
            outgoingCalls += frame
            Host.invoke(frame)
        })
    }

    @AfterTest
    fun tearDown() {
        PhoenixAttachmentBackend.resetForTest()
        AttachmentTracker.resetForTest()
    }

    @Test
    fun `fails apiRequest cleanly before any API template has been captured`() {
        val future = PhoenixAttachmentBackend.getMessage("c1", "m1")
        val ex = assertFailsWith<ExecutionException> { future.get(2, TimeUnit.SECONDS) }
        assertTrue(ex.cause is AttachmentException)
        assertEquals("Discord is not ready yet, try again", ex.cause?.message)
    }

    @Test
    fun `captures only allowlisted headers from Discord API hosts and ignores foreign hosts`() {
        // Foreign host must be ignored even if it has an Authorization header.
        PhoenixAttachmentBackend.captureApiTemplate(
            "https://evil.example/api/v9/messages",
            listOf("Authorization" to "secret-token")
        )
        assertFailsWith<ExecutionException> {
            PhoenixAttachmentBackend.getMessage("c1", "m1").get(2, TimeUnit.SECONDS)
        }

        // Real Discord host: capture only allowlisted headers, strip per-request headers.
        PhoenixAttachmentBackend.captureApiTemplate(
            "https://discord.com/api/v9/channels/500/messages",
            listOf(
                "Authorization" to "user-token",
                "User-Agent" to "Discord-Android/35815",
                "X-Super-Properties" to "props",
                "X-Discord-Locale" to "en-US",
                "X-Discord-Timezone" to "UTC",
                "Accept-Language" to "en-US",
                "If-None-Match" to "\"etag-123\"",
                "X-Context-Properties" to "ctx",
                "X-Audit-Log-Reason" to "reason",
                "X-Captcha-Key" to "captcha",
                "Content-Type" to "text/plain",
                "Content-Length" to "42"
            )
        )

        val future = PhoenixAttachmentBackend.getMessage("500", "1001")
        val sent = assertNotNull(outgoingRequests.lastOrNull())
        assertEquals("GET", sent.method)
        assertEquals("https://discord.com/api/v9/channels/500/messages/1001", sent.url)
        val headerNames = sent.headers.map { it.first }
        assertEquals(
            listOf("Authorization", "User-Agent", "X-Super-Properties", "X-Discord-Locale", "X-Discord-Timezone", "Accept-Language"),
            headerNames
        )

        // Complete reply so watchdog is cleaned up.
        deliverEvent(
            Http(
                id = sent.id,
                status = 200,
                payload = """{"id":"1001","channel_id":"500","content":"hi","attachments":[]}""".toByteArray()
            )
        )
        val msg = future.get(2, TimeUnit.SECONDS)
        assertEquals("1001", msg.id)
    }

    @Test
    fun `routes Upload progress to matching upload, ignores foreign ids, and resets stall watchdog`() {
        PhoenixAttachmentBackend.uploadStallTimeoutMs = 150L
        val slot = UploadSlot("0", "https://storage.googleapis.com/upload/0", "f/0")
        val file = PickedFile("picked://p1", "video.mp4", "video/mp4", 1000)
        val percents = CopyOnWriteArrayList<Int>()

        val future = PhoenixAttachmentBackend.uploadFile(
            slot = slot,
            file = file,
            onProgress = { percents += it },
            onCancelHandle = { }
        )
        val uploadCall = assertNotNull(outgoingUploads.lastOrNull())

        // Foreign upload id must NOT be consumed by PhoenixAttachmentBackend (deliver returns non-null frame).
        val foreignDelivered = deliverEvent(Upload(id = uploadCall.id + 999, sent = 50, total = 100))
        assertNotNull(foreignDelivered, "Foreign Upload events must pass through untouched")

        // Matching upload progress IS consumed (deliver returns null) and resets stall watchdog across >150ms.
        Thread.sleep(90)
        val ownDelivered = deliverEvent(Upload(id = uploadCall.id, sent = 500, total = 1000))
        assertNull(ownDelivered, "Own Upload progress event should be consumed")
        assertEquals(listOf(50), percents)

        Thread.sleep(90)
        deliverEvent(Http(id = uploadCall.id, status = 200))
        future.get(2, TimeUnit.SECONDS)
        assertEquals(listOf(50, 100), percents)
    }

    @Test
    fun `cancelling an upload sends Cancel after Upload, completes immediately, and ignores a late Http reply`() {
        val slot = UploadSlot("0", "https://storage.googleapis.com/upload/cancel", "f/c")
        val file = PickedFile("picked://pc", "big.mp4", "video/mp4", 5000)
        var cancelFn: (() -> Unit)? = null

        val future = PhoenixAttachmentBackend.uploadFile(
            slot = slot,
            file = file,
            onProgress = { },
            onCancelHandle = { cancelFn = it }
        )
        val uploadCall = assertNotNull(outgoingUploads.lastOrNull())
        assertEquals(listOf("upload:${uploadCall.id}"), callOrder)

        assertNotNull(cancelFn).invoke()
        assertEquals(listOf("upload:${uploadCall.id}", "cancel:${uploadCall.id}"), callOrder)

        // Future must already be cancelled without waiting for a host Http reply.
        assertFailsWith<CancellationException> { future.get(2, TimeUnit.SECONDS) }

        // A late Http reply for the cancelled upload is ignored cleanly.
        deliverEvent(Http(id = uploadCall.id, status = 200))
    }

    @Test
    fun `times out an apiRequest and a stalled upload when the host never replies`() {
        PhoenixAttachmentBackend.captureApiTemplate(
            "https://discord.com/api/v9/users/@me",
            listOf("Authorization" to "user-token")
        )
        PhoenixAttachmentBackend.apiTimeoutMs = 60L
        PhoenixAttachmentBackend.uploadStallTimeoutMs = 60L

        val apiFuture = PhoenixAttachmentBackend.getMessage("500", "9999")
        val apiEx = assertFailsWith<ExecutionException> { apiFuture.get(2, TimeUnit.SECONDS) }
        assertEquals("Request timed out", apiEx.cause?.message)

        val uploadFuture = PhoenixAttachmentBackend.uploadFile(
            slot = UploadSlot("0", "https://storage.googleapis.com/upload/stall", "f/s"),
            file = PickedFile("picked://stall", "clip.mp4", "video/mp4", 1000),
            onProgress = { },
            onCancelHandle = { }
        )
        val uploadEx = assertFailsWith<ExecutionException> { uploadFuture.get(2, TimeUnit.SECONDS) }
        assertEquals("Upload timed out", uploadEx.cause?.message)
        assertTrue(outgoingCancels.isNotEmpty(), "Timed-out upload should send Networking.Cancel")
    }

    @Test
    fun `marks a PATCH that got no answer as an unknown outcome`() {
        PhoenixAttachmentBackend.captureApiTemplate(
            "https://discord.com/api/v9/users/@me",
            listOf("Authorization" to "user-token")
        )
        PhoenixAttachmentBackend.apiTimeoutMs = 60L
        val payload = JSONArray().put(JSONObject().put("id", "1"))
        fun failure(future: CompletableFuture<*>) =
            assertFailsWith<ExecutionException> { future.get(2, TimeUnit.SECONDS) }.cause

        assertTrue(failure(PhoenixAttachmentBackend.patchMessageAttachments("500", "1001", payload)) is UnknownOutcomeException)

        PhoenixAttachmentBackend.apiTimeoutMs = 5_000L
        val dropped = PhoenixAttachmentBackend.patchMessageAttachments("500", "1001", payload)
        deliverEvent(Http(id = assertNotNull(outgoingRequests.lastOrNull()).id, status = 0, error = "connection reset"))
        assertTrue(failure(dropped) is UnknownOutcomeException)

        val rejected = PhoenixAttachmentBackend.patchMessageAttachments("500", "1001", payload)
        deliverEvent(Http(id = assertNotNull(outgoingRequests.lastOrNull()).id, status = 403, payload = "{}".toByteArray()))
        val rejection = failure(rejected)
        assertTrue(rejection is AttachmentException && rejection !is UnknownOutcomeException)
    }

    @Test
    fun `treats 200 PATCH as success even if response JSON is unparseable`() {
        PhoenixAttachmentBackend.captureApiTemplate(
            "https://canary.discord.com/api/v9/users/@me",
            listOf("Authorization" to "user-token")
        )
        val future = PhoenixAttachmentBackend.patchMessageAttachments(
            "500",
            "1001",
            JSONArray().put(JSONObject().put("id", "1"))
        )
        val sent = assertNotNull(outgoingRequests.lastOrNull())
        deliverEvent(Http(id = sent.id, status = 200, payload = "not-json".toByteArray()))

        val result = future.get(2, TimeUnit.SECONDS)
        assertEquals("1001", result.id)
        assertEquals("500", result.channelId)
    }

    @Test
    fun `releases files picked after the picker timed out`() {
        PhoenixAttachmentBackend.pickerTimeoutMs = 60L
        val future = PhoenixAttachmentBackend.pickFiles(PickerKind.MEDIA, 1)
        val pick = assertNotNull(outgoingPicks.lastOrNull())
        assertFailsWith<ExecutionException> { future.get(2, TimeUnit.SECONDS) }

        fun bridgeRecord(vararg entries: Pair<String, WireValue>) = WireValue.Record(
            entries.associateTo(LinkedHashMap()) { (name, value) -> GuestRuntime.bridgeId(name)!! to value }
        )
        val file = bridgeRecord(
            "handle" to wire("picked://late"),
            "name" to wire("late.jpg"),
            "mime" to wire("image/jpeg"),
            "size" to wire(10L)
        )
        deliverEvent(Picked(bridgeRecord("id" to wire(pick.id), "files" to WireValue.Array(listOf(file)))))

        assertEquals(listOf(listOf("picked://late")), outgoingReleases.map { it.handles })
    }

    private fun deliverEvent(event: Any): ByteArray? {
        lateinit var frame: ByteArray
        val currentCall = { f: ByteArray ->
            outgoingCalls += f
            Host.invoke(f)
            Unit
        }
        Phoenix.connect(enqueue = { frame = it }, call = currentCall)
        when (event) {
            is Http -> Host.send(event)
            is Upload -> Host.send(event)
            is Picked -> Host.send(event)
            else -> error("Unsupported event $event")
        }
        return FakeDiscord.deliver(frame)
    }

    companion object {
        private var currentTest: PhoenixAttachmentBackendTest? = null

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            PhoenixAttachmentBackend.ensureInstalled()
            Phoenix.ungated {
                Host.on(Networking.Request) { req ->
                    currentTest?.outgoingRequests?.add(req)
                    currentTest?.callOrder?.add("request:${req.id}")
                    true
                }
                Host.on(Networking.Upload) { up ->
                    currentTest?.outgoingUploads?.add(up)
                    currentTest?.callOrder?.add("upload:${up.id}")
                    true
                }
                Host.on(MediaPicker.Pick) { pick ->
                    currentTest?.outgoingPicks?.add(pick)
                    true
                }
                Host.on(MediaPicker.Release) { release ->
                    currentTest?.outgoingReleases?.add(release)
                    true
                }
                Host.on(Networking.Cancel) { cancel ->
                    currentTest?.outgoingCancels?.add(cancel)
                    currentTest?.callOrder?.add("cancel:${cancel.id}")
                    true
                }
            }
        }
    }

    @BeforeTest
    fun bindInstance() {
        currentTest = this
    }

    @AfterTest
    fun unbindInstance() {
        currentTest = null
    }
}
