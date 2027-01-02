// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.phoenix

import android.os.Handler
import android.os.Looper
import app.bliola.extension.discord.appearance.ViewColors
import app.bliola.extension.discord.appearance.recolorNativeParts
import app.bliola.extension.discord.appearance.wallpaper
import app.bliola.extension.discord.sharing.deleteLoginCopy
import app.reseam.discord.phoenix.Phoenix
import app.reseam.discord.phoenix.host.Host
import app.reseam.discord.phoenix.ui.Views
import com.discord.nativeapp.leyline.bridge.WasmRuntime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Stands between Discord's Java code and Phoenix, its native guest. The bridge patch redirects Discord's
 * calls of [WasmRuntime] to the methods of the same name here, all of which run on the guest's thread.
 */
object GuestRuntime {
    private val posters = GuestPosters()

    // The share page's guest can start on its own thread at the same time.
    private val colors by lazy { wallpaper?.let { ViewColors(viewProps(), it) } }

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
    fun nativeCreateLinked(bridge: WasmRuntime.Bridge): Long {
        if (!Phoenix.installed) {
            Phoenix.install(bridgeNames(), viewProps())
            handleGatewayFrames()
            deleteLoginCopy()
            wallpaper?.let(::recolorNativeParts)
            registerFeatures()
            posters.connect()
        }
        val handler = Handler(Looper.myLooper()!!)
        val edited = EditedBridge(bridge, colors)
        val created = GuestPoster(
            post = { task -> handler.post(task) },
            nativeDispatch = { handle, frame -> WasmRuntime.nativeDispatch(handle, frame) },
            invoke = { frame -> bridge.invoke(frame) },
            applyOps = { ops -> edited.applyOps(ops, ops.size) }
        )
        posters.start(created)
        return WasmRuntime.nativeCreateLinked(edited).also { handle -> posters.register(handle, created) }
    }

    @JvmStatic
    fun nativeDestroy(handle: Long) {
        posters.destroy(handle)
        WasmRuntime.nativeDestroy(handle)
    }

    @JvmStatic
    fun nativeDispatch(handle: Long, frame: ByteArray): Boolean {
        // Events a handler sends while it runs are posted, so they follow this frame.
        val events = editEvents(frame) { event -> Host.deliver(event).also { Host.delivered() } } ?: return true
        if (onSharePage.get()) return WasmRuntime.nativeDispatch(handle, events)
        return WasmRuntime.nativeDispatch(handle, SameFrame.dispatch(events) ?: return true)
    }
}

/**
 * Whether this thread is of Discord's share page, which runs a guest of its own, often beside the one with the chats. It
 * is set while Android creates that page, and the thread that the page starts for its guest inherits it.
 */
internal val onSharePage = object : InheritableThreadLocal<Boolean>() {
    override fun initialValue() = false
}

/** Android's Back, which closes what is open on top or leaves the screen. */
internal object BackPress {
    // The frame Discord's activity gives Phoenix for Back.
    private val FRAME = byteArrayOf(1, 2)

    @Volatile
    private var dispatch: (ByteArray) -> Unit = {}

    fun connect(dispatch: (ByteArray) -> Unit) {
        this.dispatch = dispatch
    }

    fun send() = dispatch(FRAME.copyOf())
}

private val forgetters = CopyOnWriteArrayList<() -> Unit>()

/** A set of view ids that [forgetViews] empties, since a guest that starts may number its views afresh. */
internal fun viewIdSet(): MutableSet<Int> = ConcurrentHashMap.newKeySet<Int>().also { onForgetViews(it::clear) }

/** Runs [forget] with [forgetViews], for anything else a feature keeps about the views of one guest. */
internal fun onForgetViews(forget: () -> Unit) {
    forgetters += forget
}

/** Call when the guest with the chats starts, so no feature acts on a view id the previous guest used. */
internal fun forgetViews() {
    Views.reset()
    forgetters.forEach { it() }
}

/** Tracks live guests by handle so tearing down an old host still zeroes its poster after a newer one starts. */
internal class GuestPosters {
    private val live = ConcurrentHashMap<Long, GuestPoster>()

    // The guest of the current thread, as each guest runs on its own.
    private val own = ThreadLocal<GuestPoster>()

    @Volatile
    private var chats: GuestPoster? = null

    /** Has what a feature sends go to the guest it runs for, and from any other thread to the one with the chats. */
    fun connect() {
        val guest = { own.get() ?: chats }
        Phoenix.connect(enqueue = { guest()?.dispatch(it) }, call = { guest()?.call(it) })
    }

    /** Call it on a guest's thread as the guest starts. phoenix-runtime holds the views of one guest, the one with the chats. */
    fun start(poster: GuestPoster) {
        own.set(poster)
        if (onSharePage.get()) return
        forgetViews()
        chats = poster
        Views.connect(poster::dispatch)
        BackPress.connect(poster::dispatch)
        Views.connectRenderer(poster::render)
        Redraws.connect(poster::render)
    }

    fun register(handle: Long, poster: GuestPoster) {
        if (handle == 0L) return
        poster.handle = handle
        live[handle] = poster
    }

    fun destroy(handle: Long) {
        live.remove(handle)?.handle = 0
    }
}

/** Posts our own frames on the guest's thread, as Phoenix must not be entered from inside its own calls. */
internal class GuestPoster(
    private val post: (() -> Unit) -> Unit,
    private val nativeDispatch: (Long, ByteArray) -> Unit,
    private val invoke: (ByteArray) -> Unit,
    private val applyOps: (ByteArray) -> Unit
) {
    /** Zero before the guest exists and once it is destroyed, when tasks posted earlier can still run. */
    @Volatile
    var handle = 0L

    fun dispatch(frame: ByteArray) = enqueue { active -> nativeDispatch(active, frame) }

    fun call(frame: ByteArray) = enqueue { invoke(frame) }

    fun render(ops: ByteArray) = render { ops }

    fun render(batch: () -> ByteArray?) = enqueue { batch()?.let(applyOps) }

    private fun enqueue(task: (Long) -> Unit) {
        post {
            val active = handle
            if (active != 0L) task(active)
        }
    }
}

/** [colors] are those the views get, or null for Discord's own. */
internal class EditedBridge(
    private val discord: WasmRuntime.Bridge,
    private val colors: ViewColors? = null
) : WasmRuntime.Bridge by discord {
    override fun invoke(frame: ByteArray): ByteArray? {
        // Discord takes view ops here too, after four zero bytes.
        if (frame.size >= Int.SIZE_BYTES && (0 until Int.SIZE_BYTES).all { frame[it] == 0.toByte() }) {
            applyOps(frame.copyOfRange(Int.SIZE_BYTES, frame.size), frame.size - Int.SIZE_BYTES)
            return null
        }
        val call = Host.invoke(frame) ?: return Host.taken(frame)
        return Host.reply(call, discord.invoke(call))?.let(::withNewPayload)
    }

    override fun applyOps(ops: ByteArray, length: Int) {
        val unedited = onSharePage.get()
        if (unedited && colors == null) return discord.applyOps(ops, length)
        val edited = if (unedited) ops.copyOf(length) else RowOrder.apply(Views.render(ops, length))
        // After the features, which tell Discord's themes apart by their colors.
        colors?.recolorInPlace(edited)
        discord.applyOps(edited, edited.size)
    }
}
