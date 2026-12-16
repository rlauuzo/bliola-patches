// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.host.Networking
import app.reseam.discord.phoenix.host.event.Http
import app.reseam.discord.phoenix.host.event.Ws
import kotlin.test.assertNotNull
import org.json.JSONObject

/** Result of sending a Phoenix [Networking.Request] through the bridge. */
internal data class RequestResult(val forwarded: Boolean, val reply: Http?, val forwardedBody: JSONObject? = null)

/** Discord's side of the bridge. A process has one Phoenix, so the test classes share it and its features. */
internal object FakeDiscord {
    /**
     * The view props of this fake Discord, which [ViewBatch] keys by their index here. One Phoenix renders for every
     * test class, so this holds every prop their view features read.
     */
    val VIEW_PROPS = listOf(
        "accessibilityId", "role", "hidden", "on", "uri",
        "accessibilityChecked", "enabled", "opacity", "accessibilityDisabled", "pointerEvents"
    )

    private var lastHttp: Http? = null

    /** Call this before a test class adds its features. */
    fun install() {
        if (Phoenix.installed) return
        // The runtime lists the calls and events it uses, but not their modules.
        val names = Phoenix::class.java.getResource("/META-INF/phoenix/host-names.txt")!!.readText().lines() +
                listOf("Networking", "AppIcon", "MediaTranscoder")
        Phoenix.install(names.toTypedArray(), VIEW_PROPS.toTypedArray())
        handleGatewayFrames()
        Host.onEvent(Http) { lastHttp = it }
    }

    /** The gateway event as Discord queues it for Phoenix. */
    fun gatewayFrame(payload: String, rawLength: Long? = 40): ByteArray {
        lateinit var frame: ByteArray
        Phoenix.connect(enqueue = { frame = it }, call = { })
        Host.send(Ws(id = 1, event = "binary", rawLength = rawLength, payload = payload.toByteArray()))
        return frame
    }

    /** What Phoenix gets of [frame], or null when a feature drops it. */
    fun deliver(frame: ByteArray): ByteArray? = try {
        Host.deliver(frame)
    } finally {
        Host.delivered()
    }

    /** The data of the gateway event Phoenix gets when the server sends [data] as event [type]. */
    fun received(type: String, data: String): JSONObject =
        json(deliver(gatewayFrame("""{"t":"$type","s":1,"op":0,"d":$data}"""))).getJSONObject("d")

    /** Sends a Phoenix HTTP request through the bridge and returns whether it reached Discord plus any synthetic reply. */
    fun request(method: String, url: String, payload: String = ""): RequestResult {
        var call: ByteArray? = null
        var replyFrame: ByteArray? = null
        Phoenix.connect(enqueue = { replyFrame = it }, call = { call = it })
        Host.call(Networking.Request, Networking.Request(7, method, url, emptyList(), payload = payload.toByteArray()))
        val invoked = Host.invoke(assertNotNull(call))
        val forwarded = invoked != null
        val forwardedBody = invoked?.let(::jsonOrNull)
        val reply = replyFrame?.let { frame ->
            lastHttp = null
            deliver(frame)
            lastHttp
        }
        return RequestResult(forwarded, reply, forwardedBody)
    }

    /** The body Phoenix gets when the server answers its request of [url] with [body]. */
    fun response(url: String, body: String, method: String = "GET", requestBody: String = ""): JSONObject {
        lateinit var request: ByteArray
        lateinit var response: ByteArray
        Phoenix.connect(enqueue = { response = it }, call = { request = it })
        Host.call(Networking.Request, Networking.Request(7, method, url, emptyList(), payload = requestBody.toByteArray()))
        Host.invoke(request)
        Host.send(Http(id = 7, status = 200, payload = body.toByteArray()))
        return json(deliver(response))
    }

    private fun json(delivered: ByteArray?): JSONObject {
        val text = assertNotNull(delivered).decodeToString()
        return JSONObject(text.substring(text.indexOf('{')))
    }

    private fun jsonOrNull(bytes: ByteArray): JSONObject? {
        val text = bytes.decodeToString()
        val start = text.indexOf('{')
        return if (start >= 0) runCatching { JSONObject(text.substring(start)) }.getOrNull() else null
    }
}
