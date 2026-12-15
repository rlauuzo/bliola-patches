// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import android.os.Handler
import android.os.Looper
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.ui.Views
import com.discord.nativeapp.leyline.bridge.WasmRuntime

/**
 * Stands between Discord's Java code and Phoenix, its native guest. The bridge patch redirects Discord's
 * calls of [WasmRuntime] to the methods of the same name here, all of which run on the guest's thread.
 */
object GuestRuntime {
    private var poster: GuestPoster? = null

    /** Feature patches add a call to their feature here. */
    @JvmStatic
    fun registerFeatures() {
    }

    /** The bridge patch fills this in. */
    @JvmStatic
    fun bridgeNames(): Array<String> = throw NotImplementedError()

    /** The bridge patch fills this in. */
    @JvmStatic
    fun viewProps(): Array<String> = throw NotImplementedError()

    @JvmStatic
    fun nativeCreateLinked(bridge: WasmRuntime.Bridge): Long = create(bridge, WasmRuntime::nativeCreateLinked)

    @JvmStatic
    fun nativeCreateMapped(bridge: WasmRuntime.Bridge, path: String, offset: Long, length: Long): Long =
        create(bridge) { WasmRuntime.nativeCreateMapped(it, path, offset, length) }

    @JvmStatic
    fun nativeCreatePrecompiled(bridge: WasmRuntime.Bridge, path: String): Long =
        create(bridge) { WasmRuntime.nativeCreatePrecompiled(it, path) }

    @JvmStatic
    fun nativeDestroy(handle: Long) {
        poster?.takeIf { it.handle == handle }?.handle = 0
        WasmRuntime.nativeDestroy(handle)
    }

    @JvmStatic
    fun nativeDispatch(handle: Long, frame: ByteArray): Boolean {
        // Events a handler sends while it runs are posted, so they follow this frame.
        val events = editEvents(frame) { event -> Host.deliver(event).also { Host.delivered() } } ?: return true
        return WasmRuntime.nativeDispatch(handle, Views.dispatch(events) ?: return true)
    }

    private fun create(bridge: WasmRuntime.Bridge, create: (WasmRuntime.Bridge) -> Long): Long {
        if (!Phoenix.installed) {
            Phoenix.install(bridgeNames(), viewProps())
            handleGatewayFrames()
            registerFeatures()
        }
        Views.reset()
        val created = GuestPoster(bridge)
        poster = created
        Phoenix.connect(enqueue = created::dispatch, call = created::call)
        Views.connect(created::dispatch)
        Views.connectRenderer(created::render)
        return create(EditedBridge(bridge)).also { created.handle = it }
    }
}

/** Posts our own frames on the guest's thread, as Phoenix must not be entered from inside its own calls. */
private class GuestPoster(private val bridge: WasmRuntime.Bridge) {
    private val thread = Handler(Looper.myLooper()!!)

    /** Zero before the guest exists and once it is destroyed, when tasks posted earlier can still run. */
    var handle = 0L

    fun dispatch(frame: ByteArray) = post { WasmRuntime.nativeDispatch(handle, frame) }

    fun call(frame: ByteArray) = post { bridge.invoke(frame) }

    fun render(ops: ByteArray) = post {
        val edited = Views.render(ops, ops.size)
        bridge.applyOps(edited, edited.size)
    }

    private fun post(task: () -> Unit) {
        thread.post { if (handle != 0L) task() }
    }
}

private class EditedBridge(private val discord: WasmRuntime.Bridge) : WasmRuntime.Bridge by discord {
    override fun invoke(frame: ByteArray): ByteArray? {
        // Discord takes view ops here too, after four zero bytes.
        if (frame.size >= Int.SIZE_BYTES && (0 until Int.SIZE_BYTES).all { frame[it] == 0.toByte() }) {
            applyOps(frame.copyOfRange(Int.SIZE_BYTES, frame.size), frame.size - Int.SIZE_BYTES)
            return null
        }
        val call = Host.invoke(frame) ?: return null
        return Host.reply(call, discord.invoke(call))
    }

    override fun applyOps(ops: ByteArray, length: Int) {
        val edited = Views.render(ops, length)
        discord.applyOps(edited, edited.size)
    }
}
