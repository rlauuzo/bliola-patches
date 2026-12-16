// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import app.bliola.extension.discord.phoenix.FakeDiscord
import app.bliola.extension.discord.settings.Applies
import app.bliola.extension.discord.settings.Switch
import app.bliola.extension.discord.settings.SwitchBoard
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.MediaTranscoder
import app.reseam.discord.phoenix.host.event.Transcode
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.BeforeClass

class MediaTest {
    private fun decode(id: Int, contentType: String, payload: ByteArray) {
        var call: ByteArray? = null
        Phoenix.connect(enqueue = { }, call = { call = it })
        Host.call(MediaTranscoder.DecodeImage, MediaTranscoder.DecodeImage(id, contentType, payload = payload))
        Host.invoke(FakeDiscord.asPhoenixCall(assertNotNull(call)))
    }

    private fun encode(id: Int, width: Int, height: Int, quality: Double): Double {
        var call: ByteArray? = null
        observedEncodeQuality = null
        Phoenix.connect(enqueue = { }, call = { call = it })
        Host.call(MediaTranscoder.EncodeImage, MediaTranscoder.EncodeImage(id, width, height, quality))
        Host.invoke(FakeDiscord.asPhoenixCall(assertNotNull(call)))
        return assertNotNull(observedEncodeQuality)
    }

    private fun cancel(id: Int) {
        var call: ByteArray? = null
        Phoenix.connect(enqueue = { }, call = { call = it })
        Host.call(MediaTranscoder.Cancel, MediaTranscoder.Cancel(id))
        Host.invoke(FakeDiscord.asPhoenixCall(assertNotNull(call)))
    }

    private fun deliverTranscode(event: Transcode): Transcode {
        var frame: ByteArray? = null
        observedTranscode = null
        Phoenix.connect(enqueue = { frame = it }, call = { })
        Host.send(event)
        FakeDiscord.deliver(assertNotNull(frame))
        return assertNotNull(observedTranscode)
    }

    @Test
    fun `sets video transcoding quality to high only when better video quality is enabled`() {
        fun transcodeQuality(): String {
            var call: ByteArray? = null
            observedTranscodeQuality = null
            Phoenix.connect(enqueue = { }, call = { call = it })
            val config = MediaTranscoder.TranscodeVideo.Config(
                1280, 720, 30.0, 0, "low", 1_000_000L, 2, false, false, false, 1
            )
            val metadata = MediaTranscoder.TranscodeVideo.Metadata(1280.0, 720.0, 5000L, 1_000_000.0, "mp4", 30.0, false, 0)
            Host.call(MediaTranscoder.TranscodeVideo, MediaTranscoder.TranscodeVideo(1, "/tmp/a.mp4", "video/mp4", config, metadata))
            Host.invoke(FakeDiscord.asPhoenixCall(assertNotNull(call)))
            return assertNotNull(observedTranscodeQuality)
        }

        fun supportQuality(): String {
            var call: ByteArray? = null
            observedSupportQuality = null
            Phoenix.connect(enqueue = { }, call = { call = it })
            val config = MediaTranscoder.VideoEncodingSupport.Config(
                1280, 720, 30.0, 0, "low", 1_000_000L, 2, false, false, false, 1
            )
            Host.call(MediaTranscoder.VideoEncodingSupport, MediaTranscoder.VideoEncodingSupport(config))
            Host.invoke(FakeDiscord.asPhoenixCall(assertNotNull(call)))
            return assertNotNull(observedSupportQuality)
        }

        assertEquals("low", transcodeQuality())
        assertEquals("low", supportQuality())

        board.set(videoQualitySwitch, true)
        try {
            assertEquals("high", transcodeQuality())
            assertEquals("high", supportQuality())
        } finally {
            board.set(videoQualitySwitch, false)
        }
    }

    @Test
    fun `returns original bytes for full-size JPEG, PNG, GIF, WebP, and parameterized MIME types`() {
        val reencoded = "reencoded-jpeg".toByteArray()
        val types = listOf("image/jpeg", "image/png", "image/gif", "image/webp", "IMAGE/PNG; charset=binary")

        board.set(imageQualitySwitch, true)
        try {
            types.forEachIndexed { index, type ->
                val id = 10 + index
                val original = "original-$type".toByteArray()
                decode(id, type, original)
                deliverTranscode(Transcode(id = id, width = 1000, height = 800))
                assertEquals(0.8, encode(id, 1000, 800, 0.8))
                val result = deliverTranscode(Transcode(id = id, payload = reencoded))
                assertContentEquals(original, result.payload, "Expected original bytes for $type")
            }
        } finally {
            board.set(imageQualitySwitch, false)
        }
    }

    @Test
    fun `raises encode quality to 0_95 for full-size HEIC uploads and leaves downscaled HEIC alone`() {
        val heicBytes = "raw-heic".toByteArray()
        val jpegBytes = "high-quality-jpeg".toByteArray()

        board.set(imageQualitySwitch, true)
        try {
            decode(20, "image/heic", heicBytes)
            deliverTranscode(Transcode(id = 20, width = 2000, height = 1500))
            assertEquals(0.95, encode(20, 2000, 1500, 0.75))
            val result = deliverTranscode(Transcode(id = 20, payload = jpegBytes))
            assertContentEquals(jpegBytes, result.payload)

            // Downscaled HEIC keeps Phoenix's requested quality.
            decode(21, "image/heic", heicBytes)
            deliverTranscode(Transcode(id = 21, width = 2000, height = 1500))
            assertEquals(0.75, encode(21, 512, 384, 0.75))
            assertContentEquals(jpegBytes, deliverTranscode(Transcode(id = 21, payload = jpegBytes)).payload)
        } finally {
            board.set(imageQualitySwitch, false)
        }
    }

    @Test
    fun `leaves resized images, cancelled uploads, errors, and mid-upload switch-offs untouched`() {
        val original = "full-image".toByteArray()
        val resized = "small-avatar".toByteArray()

        board.set(imageQualitySwitch, true)
        try {
            // Downscaled image (e.g. avatar) keeps Phoenix's encode quality and resized output.
            decode(30, "image/jpeg", original)
            deliverTranscode(Transcode(id = 30, width = 1000, height = 1000))
            assertEquals(0.8, encode(30, 256, 256, 0.8))
            assertContentEquals(resized, deliverTranscode(Transcode(id = 30, payload = resized)).payload)

            // Cancelled upload forgets original bytes.
            decode(31, "image/webp", original)
            deliverTranscode(Transcode(id = 31, width = 500, height = 500))
            cancel(31)
            assertContentEquals(resized, deliverTranscode(Transcode(id = 31, payload = resized)).payload)

            // Failed decode removes tracked entry so a reused id cannot inherit it.
            decode(32, "image/png", original)
            deliverTranscode(Transcode(id = 32, error = "corrupt"))
            assertContentEquals(resized, deliverTranscode(Transcode(id = 32, payload = resized)).payload)

            // Failed encode does not swap payload.
            decode(33, "image/gif", original)
            deliverTranscode(Transcode(id = 33, width = 500, height = 500))
            encode(33, 500, 500, 0.8)
            val failed = deliverTranscode(Transcode(id = 33, error = "oom", payload = byteArrayOf()))
            assertEquals(0, failed.payload.size)

            // Turning the switch off mid-upload drops tracked bytes and does not swap even if turned back on.
            decode(34, "image/png", original)
            board.set(imageQualitySwitch, false)
            deliverTranscode(Transcode(id = 34, width = 500, height = 500))
            board.set(imageQualitySwitch, true)
            encode(34, 500, 500, 0.8)
            assertContentEquals(resized, deliverTranscode(Transcode(id = 34, payload = resized)).payload)

            // Encoding at a smaller size while disabled also evicts the tracked entry even if re-enabled before reply.
            decode(35, "image/png", original)
            deliverTranscode(Transcode(id = 35, width = 1000, height = 1000))
            board.set(imageQualitySwitch, false)
            assertEquals(0.8, encode(35, 256, 256, 0.8))
            board.set(imageQualitySwitch, true)
            assertContentEquals(resized, deliverTranscode(Transcode(id = 35, payload = resized)).payload)
        } finally {
            board.set(imageQualitySwitch, false)
        }
    }

    companion object {
        private val board = SwitchBoard(read = { null }, write = { _, _ -> }, refresh = { })
        private lateinit var videoQualitySwitch: Switch
        private lateinit var imageQualitySwitch: Switch
        private var observedTranscodeQuality: String? = null
        private var observedSupportQuality: String? = null
        private var observedEncodeQuality: Double? = null
        private var observedTranscode: Transcode? = null

        @BeforeClass
        @JvmStatic
        fun install() {
            FakeDiscord.install()
            videoQualitySwitch = board.add("betterVideoQuality", "Media", "Better video quality", "", default = false, Applies.AT_ONCE)
                .also(::betterVideoQuality)
            imageQualitySwitch = board.add("betterImageQuality", "Media", "Better image quality", "", default = false, Applies.AT_ONCE)
                .also(::betterImageQuality)
            Host.on(MediaTranscoder.TranscodeVideo) {
                observedTranscodeQuality = it.config.quality
                true
            }
            Host.on(MediaTranscoder.VideoEncodingSupport) {
                observedSupportQuality = it.config.quality
                true
            }
            Host.on(MediaTranscoder.EncodeImage) {
                observedEncodeQuality = it.quality
                true
            }
            Host.onEvent(Transcode) { observedTranscode = it }
        }
    }
}
